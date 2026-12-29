package dittocad.kernel.check

import dittocad.kernel.boolean.overlapping
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.geometry.signedDistance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.edgesWhere
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.facesReached
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Where an edge of a shell passes through one of the same shell's faces, from one side of it to the other, at a point
 * inside the face: a shell passing through itself. Its faces' boundaries need not cross for that ([EdgeCrossings]): a
 * face folded down through the floor of the solid crosses it along a ring inside the floor, and its own edges pass
 * through the floor where the ring turns, with every face a region of its surface, every edge used rightly once each
 * way and the shell facing out. Every curve where two faces of a shell pass through each other ends on an edge passing
 * through one of them or runs round inside both; a ring inside both is not found here.
 *
 * A void must stay inside its shell. Two outward lumps of a file may overlap ([BodyCheck]'s orientation), as a
 * bearing's shield pressed into its ring. Faces on a searched surface, a B-spline's, are not asked, as [EdgeCrossings]
 * asks none. Where [fresh] faces are given, a pair is asked only where the face or one beside the edge is one of them:
 * a pair of faces kept as they were passed through each other before, or not.
 */
internal class Piercings(private val tolerance: Tolerance) {

    /** An edge, [edge], passing through [face] at [at], and the faces beside the edge. */
    class Piercing(val at: Vec3, val edge: Edge, val face: Face, val beside: List<Face>, val sameShell: Boolean)

    /**
     * The first edge of [body] passing through its shell or crossing a void; null where none does. [before], the solids the
     * body was made from, carry such a pass over where one of them passes through itself there on the same surfaces.
     */
    fun of(body: Body, fresh: List<Face>? = null, before: List<Body> = emptyList()): Piercing? {
        val shellOf = shellsOf(body, fresh)
        val across = body.facesOf
        val inward = mutableMapOf<Int, Boolean>()
        fun void(face: Face) = inward.getOrPut(shellOf(face)) { body.inwardShell(face, tolerance) }
        return pairs(body, fresh, before).asSequence()
            .onEach { CheckWork.piercingPairs++ }
            .filter { (edge, face) ->
                val beside = across.getValue(edge)
                face !in beside && !misses(face.surface, edge.box, face.box, tolerance.linear)
            }
            .firstNotNullOfOrNull { (edge, face) ->
                CheckWork.pierced++
                val beside = across.getValue(edge)
                val own = beside.all { shellOf(it) == shellOf(face) }
                val at = outcomeOf { through(edge, face, own) }.orNull() ?: return@firstNotNullOfOrNull null
                if (!own && !beside.any(::void) && !void(face)) return@firstNotNullOfOrNull null
                Piercing(at, edge, face, beside, own)
                    .takeUnless { before.any { solid -> passedThroughIn(solid, it) } }
            }
    }

    /**
     * The pairs of [body]'s edges and its faces not on a searched surface whose boxes meet, in the order testing every
     * pair gives, of those holding a face of [fresh] or an edge beside one that none of [before] holds where the shells
     * were carried from it ([dittocad.kernel.topology.Shelled.carried]), or all where none is given: those edges are looked up among the boxes of the faces along them ([Body.facesReached]), and the fresh faces among
     * the boxes of the edges its surface passes through, so only the boxes near what is fresh are asked.
     */
    private fun pairs(body: Body, fresh: List<Face>?, before: List<Body>): List<Pair<Edge, Face>> {
        val margin = tolerance.linear
        if (fresh == null) {
            return overlapping(body.facesOf.keys.toList(), body.faces.filterNot { it.surface.isSearched }, margin, Edge::box, Face::box)
        }
        // An edge kept as it was passes through a face kept as it was, in a shell carried as it was, as it did before:
        // only the fresh faces ask it.
        val carried = body.shelledHeld.value.carried
        val besideFresh = fresh.flatMap { it.edges }.distinct().filter { edge -> !carried || before.none { it.holds(edge) } }
        val near = besideFresh.flatMap { edge ->
            body.facesReached(edge, margin).filterNot { it.surface.isSearched }.map { edge to it }
        } + fresh.filterNot { it.surface.isSearched }.flatMap { face ->
            body.edgesWhere { it.overlaps(face.box, margin) && !misses(face.surface, it, it, margin) }.map { it to face }
        }
        val edges = body.inEdgeOrder
        val faces = body.inBodyOrder
        return near.distinct().sortedWith { a, b ->
            edges.compare(a.first, b.first).takeIf { it != 0 } ?: faces.compare(a.second, b.second)
        }
    }

    /**
     * A point inside [face] where [edge] passes through its surface between its ends, from one side to the other: where
     * the surface's signed distance changes sign between two of [SAMPLES] points along the edge, each side clear of the
     * surface by more than the tolerance, found by halving. An edge that touches the surface, as a run-out does the
     * round it runs on into, never changes side and is never sought along: a touch costs a search of its own and says
     * nothing here. An end of the edge on a corner of the face lies on it, however far off the surface the corner
     * stands: a file's corners lie within its fit of their faces, and an edge reaching the face's surface just short of
     * a corner it ends on past it meets the face at the corner, as it does one on it. An edge passing through and back
     * between two points is not found.
     */
    private fun through(edge: Edge, face: Face, sameShell: Boolean): Vec3? {
        val surface = face.surface
        return when {
            oneSide(edge, face) -> null
            !sameShell && edge.curve is Line && surface is Plane -> throughPlane(edge, face, surface)
            else -> sampledCrossing(edge, face)
        }
    }

    private fun sampledCrossing(edge: Edge, face: Face): Vec3? {
        val clear = tolerance.linear
        val point = doubleArrayOf(0.0, 0.0, 0.0)
        val corner = { end: Vertex -> face.edges.any { it.startVertex === end || it.endVertex === end } }
        // Each sample's side worked out as it is reached, the one before kept: no array of sides made.
        var low = if (corner(edge.startVertex)) 0.0 else side(edge, face, sample(edge, 0), point)
        for (i in 1..SAMPLES) {
            val high = if (i == SAMPLES && corner(edge.endVertex)) 0.0 else side(edge, face, sample(edge, i), point)
            val crosses = abs(low) > clear && abs(high) > clear && (low < 0.0) != (high < 0.0)
            if (crosses) crossing(edge, face, sample(edge, i - 1), sample(edge, i), low < 0.0)?.let { return it }
            low = high
        }
        return null
    }

    /**
     * Whether [edge] lies all on one side of [face]'s surface, or within the tolerance of it, worked out rather than
     * sought where the surface is a plane, whose distance runs straight: along a line it runs between its ends' distances,
     * round a circle it swings about its centre's by the radius tilted to the plane, and along a spline it lies between
     * its control points'. No two of [through]'s samples
     * can then lie clear of the surface on opposite sides, so none is asked. Most of a machined part's pairs are so.
     */
    private fun oneSide(edge: Edge, face: Face): Boolean {
        val surface = face.surface
        val curve = edge.curve
        if (curve is IntersectionCurve && (curve.first === surface || curve.second === surface)) return true
        if (boxOneSide(edge.box, surface)) return true
        return when (surface) {
            is Plane -> oneSideOfPlane(edge, surface)
            is Cylinder -> curve is Line && oneSideOfCylinder(curve, edge.start, edge.end, surface)
            is Sphere -> curve is Line && oneSideOfSphere(curve, edge.start, edge.end, surface)
            else -> false
        }
    }

    // A crossing can fall exactly on a sample, including the middle of a pocket's straight edge.
    private fun throughPlane(edge: Edge, face: Face, plane: Plane): Vec3? {
        val from = edge.curve.point(edge.start)
        val to = edge.curve.point(edge.end)
        val a = plane.signedDistance(from)
        val b = plane.signedDistance(to)
        val point = from + (to - from) * (a / (a - b))
        return point.takeIf { face.locate(it, tolerance) == Containment.INSIDE }
    }

    private fun boxOneSide(box: Aabb, surface: Surface): Boolean = when (surface) {
        is Plane -> {
            val n = surface.frame.z
            val reach = (abs(n.x) * (box.maxX - box.minX) + abs(n.y) * (box.maxY - box.minY) + abs(n.z) * (box.maxZ - box.minZ)) / 2
            abs(surface.signedDistance(box.center)) >= reach - tolerance.linear
        }
        is Cylinder, is Sphere, is Torus -> abs(surface.signedDistance(box.center)) >= box.size.length / 2 - tolerance.linear
        else -> false
    }

    private fun oneSideOfPlane(edge: Edge, plane: Plane): Boolean {
        val (least, most) = when (val curve = edge.curve) {
            is Line -> {
                val start = plane.signedDistance(curve.point(edge.start))
                val end = plane.signedDistance(curve.point(edge.end))
                minOf(start, end) to maxOf(start, end)
            }
            is Circle -> {
                val centre = curve.frame.origin
                val middle = plane.signedDistance(centre)
                val swing = curve.radius * hypot(
                    plane.signedDistance(centre + curve.frame.x) - middle,
                    plane.signedDistance(centre + curve.frame.y) - middle,
                )
                middle - swing to middle + swing
            }
            // A spline lies within the hull of its control points where its weights are all positive: its distance from
            // the plane lies between theirs.
            is BSplineCurve -> {
                if (curve.weights?.any { it <= 0.0 } == true) return false
                var lo = Double.POSITIVE_INFINITY
                var hi = Double.NEGATIVE_INFINITY
                for (p in curve.points) {
                    val d = plane.signedDistance(p)
                    if (d < lo) lo = d
                    if (d > hi) hi = d
                }
                lo to hi
            }
            else -> return false
        }
        return least >= -tolerance.linear || most <= tolerance.linear
    }

    private fun oneSideOfCylinder(line: Line, start: Double, end: Double, cylinder: Cylinder): Boolean {
        val axis = cylinder.frame.z
        val origin = cylinder.frame.origin
        val a = line.point(start) - origin
        val b = line.point(end) - origin
        val pa = a - axis * (a dot axis)
        val pb = b - axis * (b dot axis)
        return segmentRadiusOneSide(pa, pb, cylinder.radius)
    }

    private fun oneSideOfSphere(line: Line, start: Double, end: Double, sphere: Sphere): Boolean {
        val origin = sphere.frame.origin
        return segmentRadiusOneSide(line.point(start) - origin, line.point(end) - origin, sphere.radius)
    }

    private fun segmentRadiusOneSide(pa: Vec3, pb: Vec3, radius: Double): Boolean {
        val d = pb - pa
        val dd = d dot d
        val t = if (dd > 0.0) (-(pa dot d) / dd).coerceIn(0.0, 1.0) else 0.0
        val closest = pa + d * t
        val least = sqrt(closest dot closest) - radius
        val most = sqrt(maxOf(pa dot pa, pb dot pb)) - radius
        return least >= -tolerance.linear || most <= tolerance.linear
    }

    // The parameter of [edge]'s sample [i] of [SAMPLES].
    private fun sample(edge: Edge, i: Int): Double = edge.start + (edge.end - edge.start) * i / SAMPLES

    // Where [edge] crosses [face]'s surface between [from] and [to], found by halving, if that lies inside the face.
    private fun crossing(edge: Edge, face: Face, from: Double, to: Double, belowFirst: Boolean): Vec3? {
        val point = doubleArrayOf(0.0, 0.0, 0.0)
        var a = from
        var b = to
        repeat(HALVINGS) {
            val middle = (a + b) / 2
            if ((side(edge, face, middle, point) < 0.0) == belowFirst) a = middle else b = middle
        }
        return edge.curve.point((a + b) / 2).takeIf { face.locate(it, tolerance) == Containment.INSIDE }
    }

    // How far the point of [edge] at [t] lies from [face]'s surface, signed, with [point] to hold it: no point made.
    private fun side(edge: Edge, face: Face, t: Double, point: DoubleArray): Double {
        CheckWork.sides++
        edge.curve.pointInto(t, point)
        return face.surface.signedDistance(point[0], point[1], point[2])
    }

    /**
     * Whether [solid] passed through itself where [piercing] lies: it holds a face on the pierced face's surface and one
     * on the surface of a face beside the edge, both reaching the point, as a file's wall run on through another does.
     */
    private fun passedThroughIn(solid: Body, piercing: Piercing): Boolean {
        val reaching = { face: Face -> face.locate(piercing.at, tolerance) != Containment.OUTSIDE }
        val surfaces = piercing.beside.map { it.surface }
        val near = solid.facesMeeting(Aabb(piercing.at, piercing.at), tolerance.linear)
        return near.any { it.surface === piercing.face.surface && reaching(it) } &&
            near.any { face -> surfaces.any { it === face.surface } && reaching(face) }
    }

    private companion object {
        /** How many pieces an edge is looked along in for a change of side. */
        const val SAMPLES = 32

        /** How many times the piece a change of side lies in is halved: to well under a micron on a metre's edge. */
        const val HALVINGS = 40
    }
}

/**
 * Which shell each face of [body] lies in, by number: the body's own numbering ([dittocad.kernel.topology.Shelled]),
 * carried from the body it was made from, where only the faces near [fresh] ones are asked; numbered here otherwise.
 */
internal fun shellsOf(body: Body, fresh: Collection<Face>?): (Face) -> Int = if (fresh != null) {
    body.shelledHeld.value::shellOf
} else {
    LinkedHashMap<Face, Int>().also { of -> body.shells.forEachIndexed { index, shell -> shell.forEach { of[it] = index } } }::getValue
}
