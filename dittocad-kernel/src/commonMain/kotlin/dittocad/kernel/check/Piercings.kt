package dittocad.kernel.check

import dittocad.kernel.boolean.overlapping
import dittocad.kernel.construct.ambientRoundTries
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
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
import dittocad.kernel.math.Frame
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
import kotlin.concurrent.Volatile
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

    data class LineSpan(
        val line: Line,
        val from: Double,
        val to: Double,
        val surface: Surface,
        val tolerance: Tolerance,
        val firstCorner: Boolean,
        val lastCorner: Boolean,
    )

    class Searches(val tolerance: Tolerance, val faces: Set<Face>, val edges: Set<Edge>)

    /** An edge, [edge], passing through [face] at [at], and the faces beside the edge. */
    class Piercing(val at: Vec3, val edge: Edge, val face: Face, val beside: List<Face>, val sameShell: Boolean)

    /**
     * The first edge of [body] passing through its shell or crossing a void; null where none does. [before], the solids the
     * body was made from, carry such a pass over where one of them passes through itself there on the same surfaces.
     */
    fun of(body: Body, fresh: List<Face>? = null, before: List<Body> = emptyList()): Piercing? {
        val shellOf = shellsOf(body, fresh)
        val across = body.facesOf
        val inward = shellOf?.let { LinkedHashMap<Int, Boolean>() }
        val faceVertices = LinkedHashMap<Face, LinkedHashSet<Vertex>>()
        fun void(face: Face) = checkNotNull(inward).getOrPut(checkNotNull(shellOf)(face)) { body.inwardShell(face, tolerance) }
        val local = fresh?.let { selected(body, it, before) }
        var verified = local?.takeIf { before.size == 2 }
        val found = pairs(body, local).asSequence()
            .onEach { CheckWork.piercingPairs++ }
            .filter { (edge, face) ->
                val beside = across.getValue(edge)
                face !in beside && !misses(face.surface, edge.box, face.box, tolerance.linear)
            }
            .firstNotNullOfOrNull { (edge, face) ->
                CheckWork.pierced++
                val beside = across.getValue(edge)
                val own = shellOf == null || beside.all { shellOf(it) == shellOf(face) }
                val crossing = outcomeOf { through(edge, face, own, faceVertices) }
                // A failed search or a crossing excused by the operands proves nothing for a later check.
                if (crossing !is Outcome.Done || crossing.value != null) verified = null
                val at = crossing.orNull() ?: return@firstNotNullOfOrNull null
                if (!own && !beside.any(::void) && !void(face)) return@firstNotNullOfOrNull null
                Piercing(at, edge, face, beside, own)
                    .takeUnless { before.any { solid -> passedThroughIn(solid, it) } }
            }
        verified?.let { body.clearPiercings = it }
        return found
    }

    private fun selected(body: Body, fresh: List<Face>, before: List<Body>): Searches {
        val carried = body.shelledHeld.value.carried
        val prior = body.clearPiercings?.takeIf { before.size == 1 && it.tolerance == tolerance }
        val edges = fresh.flatMapTo(LinkedHashSet()) { it.edges }
        if (prior != null) edges.removeAll(prior.edges)
        if (carried) edges.removeAll { edge -> before.any { it.holds(edge) } }
        val faces = fresh.filterNotTo(LinkedHashSet()) { it.surface.isSearched }
        if (prior != null) faces.removeAll(prior.faces)
        return Searches(tolerance, faces, edges)
    }

    // Each search depends only on the edge or face, the result body and the tolerance.
    private fun pairs(body: Body, local: Searches?): List<Pair<Edge, Face>> {
        val margin = tolerance.linear
        if (local == null) {
            return overlapping(body.facesOf.keys.toList(), body.faces.filterNot { it.surface.isSearched }, margin, Edge::box, Face::box)
        }
        val near = local.edges.flatMap { edge ->
            body.facesReached(edge, margin).filterNot { it.surface.isSearched }.map { edge to it }
        } + local.faces.flatMap { face ->
            body.edgesWhere { it.overlaps(face.box, margin) && it.canPierce(face.surface, margin) }.map { it to face }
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
    private fun through(edge: Edge, face: Face, sameShell: Boolean, faceVertices: MutableMap<Face, LinkedHashSet<Vertex>>): Vec3? {
        val surface = face.surface
        return when {
            oneSide(edge, face) -> null
            !sameShell && edge.curve is Line && surface is Plane -> throughPlane(edge, face, surface)
            else -> sampledCrossing(edge, face, faceVertices)
        }
    }

    private fun verticesOf(face: Face, cache: MutableMap<Face, LinkedHashSet<Vertex>>): LinkedHashSet<Vertex> = cache.getOrPut(face) {
        LinkedHashSet<Vertex>(face.edges.size * 2).also { set ->
            for (edge in face.edges) {
                PiercingWork.faceEdgeScanned()
                set.add(edge.startVertex)
                set.add(edge.endVertex)
            }
        }
    }

    private fun sampledCrossing(edge: Edge, face: Face, faceVertices: MutableMap<Face, LinkedHashSet<Vertex>>): Vec3? {
        val corners = verticesOf(face, faceVertices)
        val first = edge.startVertex in corners
        val last = edge.endVertex in corners
        val line = edge.curve as? Line
        val surface = face.surface
        val tries = ambientRoundTries()
        val analytic = surface is Cone || surface is Torus
        if (tries == null || line == null || !analytic) {
            return scan(edge, face, first, last) {}
        }
        val key = LineSpan(line, edge.start, edge.end, surface, tolerance, first, last)
        if (tries.clearLines[key] != null) return null
        // A change of sign outside this trim may lie inside another trim of the same surface.
        var clear = true
        val result = scan(edge, face, first, last) { clear = false }
        if (clear) tries.clearLines[key] = Unit
        return result
    }

    private inline fun scan(edge: Edge, face: Face, first: Boolean, last: Boolean, onChange: () -> Unit): Vec3? {
        val clear = tolerance.linear
        val point = doubleArrayOf(0.0, 0.0, 0.0)
        // Each sample's side worked out as it is reached, the one before kept: no array of sides made.
        var low = if (first) 0.0 else side(edge, face, sample(edge, 0), point)
        for (i in 1..SAMPLES) {
            val high = if (i == SAMPLES && last) 0.0 else side(edge, face, sample(edge, i), point)
            val crosses = abs(low) > clear && abs(high) > clear && (low < 0.0) != (high < 0.0)
            if (crosses) {
                onChange()
                crossing(edge, face, sample(edge, i - 1), sample(edge, i), low < 0.0)?.let { return it }
            }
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
        if (boxOneSide(edge.box, surface) || (curve is Circle && roundOnOneSide(curve, surface))) return true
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

    private fun boxOneSide(box: Aabb, surface: Surface): Boolean {
        val cx = (box.minX + box.maxX) / 2.0
        val cy = (box.minY + box.maxY) / 2.0
        val cz = (box.minZ + box.maxZ) / 2.0
        val dx = box.maxX - box.minX
        val dy = box.maxY - box.minY
        val dz = box.maxZ - box.minZ
        return when (surface) {
            is Plane -> {
                val n = surface.frame.z
                val reach = (abs(n.x) * dx + abs(n.y) * dy + abs(n.z) * dz) / 2.0
                abs(surface.signedDistance(cx, cy, cz)) >= reach - tolerance.linear
            }
            is Cylinder, is Sphere, is Torus ->
                abs(surface.signedDistance(cx, cy, cz)) >= sqrt(dx * dx + dy * dy + dz * dz) / 2.0 - tolerance.linear
            else -> false
        }
    }

    private fun oneSideOfPlane(edge: Edge, plane: Plane): Boolean {
        val linear = tolerance.linear
        return when (val curve = edge.curve) {
            is Line -> {
                val ox = curve.origin.x
                val oy = curve.origin.y
                val oz = curve.origin.z
                val dx = curve.direction.x
                val dy = curve.direction.y
                val dz = curve.direction.z
                val s = edge.start
                val e = edge.end
                val start = plane.signedDistance(ox + dx * s, oy + dy * s, oz + dz * s)
                val end = plane.signedDistance(ox + dx * e, oy + dy * e, oz + dz * e)
                minOf(start, end) >= -linear || maxOf(start, end) <= linear
            }
            is Circle -> {
                val centre = curve.frame.origin
                val fx = curve.frame.x
                val fy = curve.frame.y
                val middle = plane.signedDistance(centre.x, centre.y, centre.z)
                val swing = curve.radius * hypot(
                    plane.signedDistance(centre.x + fx.x, centre.y + fx.y, centre.z + fx.z) - middle,
                    plane.signedDistance(centre.x + fy.x, centre.y + fy.y, centre.z + fy.z) - middle,
                )
                middle - swing >= -linear || middle + swing <= linear
            }
            // A spline lies within the hull of its control points where its weights are all positive: its distance from
            // the plane lies between theirs.
            is BSplineCurve -> oneSideOfSpline(curve, plane, linear)
            else -> false
        }
    }

    private fun oneSideOfSpline(curve: BSplineCurve, plane: Plane, linear: Double): Boolean {
        if (curve.weights?.any { it <= 0.0 } == true) return false
        var lo = Double.POSITIVE_INFINITY
        var hi = Double.NEGATIVE_INFINITY
        for (p in curve.points) {
            val d = plane.signedDistance(p.x, p.y, p.z)
            if (d < lo) lo = d
            if (d > hi) hi = d
        }
        return lo >= -linear || hi <= linear
    }

    private fun roundOnOneSide(circle: Circle, wall: Surface): Boolean = when (wall) {
        is Cylinder -> RoundSpan(circle, wall.frame).beside(wall.radius, tolerance.linear)
        is Cone -> RoundSpan(circle, wall.frame).beside(wall, tolerance.linear)
        is Torus -> RoundSpan(circle, wall.frame).beside(wall, tolerance.linear)
        else -> false
    }

    // Projected across the axis, the circle is an ellipse with semiaxes r and r times the cosine of the tilt.
    private class RoundSpan(private val circle: Circle, private val frame: Frame) {
        private val rim = abs(circle.radius)
        private val offset = circle.frame.origin - frame.origin
        private val level = offset dot frame.z
        private val distance = (offset - frame.z * level).length
        private val least = maxOf(0.0, distance - rim, rim * abs(frame.z dot circle.frame.z) - distance)
        private val most = distance + rim
        private val rise get() = rim * (frame.z cross circle.frame.z).length

        fun beside(radius: Double, margin: Double): Boolean = least >= radius - margin || most <= radius + margin

        fun beside(cone: Cone, margin: Double): Boolean {
            val radius = cone.radius + cone.slope * level
            val span = abs(cone.slope) * rise
            return beside(radius, margin * hypot(cone.slope, 1.0) - span)
        }

        fun beside(torus: Torus, margin: Double): Boolean {
            val span = rise
            val near = hypot(maxOf(0.0, torus.major - most, least - torus.major), maxOf(0.0, abs(level) - span))
            val far = hypot(maxOf(abs(torus.major - least), abs(torus.major - most)), abs(level) + span)
            return near >= torus.minor - margin || far <= torus.minor + margin
        }
    }

    private fun oneSideOfCylinder(line: Line, start: Double, end: Double, cylinder: Cylinder): Boolean {
        val axis = cylinder.frame.z
        val origin = cylinder.frame.origin
        val ax = line.origin.x + line.direction.x * start - origin.x
        val ay = line.origin.y + line.direction.y * start - origin.y
        val az = line.origin.z + line.direction.z * start - origin.z
        val bx = line.origin.x + line.direction.x * end - origin.x
        val by = line.origin.y + line.direction.y * end - origin.y
        val bz = line.origin.z + line.direction.z * end - origin.z
        val aDot = ax * axis.x + ay * axis.y + az * axis.z
        val bDot = bx * axis.x + by * axis.y + bz * axis.z
        val pax = ax - axis.x * aDot
        val pay = ay - axis.y * aDot
        val paz = az - axis.z * aDot
        val dx = bx - axis.x * bDot - pax
        val dy = by - axis.y * bDot - pay
        val dz = bz - axis.z * bDot - paz
        val dd = dx * dx + dy * dy + dz * dz
        val t = if (dd > 0.0) (-(pax * dx + pay * dy + paz * dz) / dd).coerceIn(0.0, 1.0) else 0.0
        val cx = pax + dx * t
        val cy = pay + dy * t
        val cz = paz + dz * t
        val pbx = pax + dx
        val pby = pay + dy
        val pbz = paz + dz
        val least = sqrt(cx * cx + cy * cy + cz * cz) - cylinder.radius
        val most = sqrt(maxOf(pax * pax + pay * pay + paz * paz, pbx * pbx + pby * pby + pbz * pbz)) - cylinder.radius
        return least >= -tolerance.linear || most <= tolerance.linear
    }

    private fun oneSideOfSphere(line: Line, start: Double, end: Double, sphere: Sphere): Boolean {
        val origin = sphere.frame.origin
        val pax = line.origin.x + line.direction.x * start - origin.x
        val pay = line.origin.y + line.direction.y * start - origin.y
        val paz = line.origin.z + line.direction.z * start - origin.z
        val pbx = line.origin.x + line.direction.x * end - origin.x
        val pby = line.origin.y + line.direction.y * end - origin.y
        val pbz = line.origin.z + line.direction.z * end - origin.z
        val dx = pbx - pax
        val dy = pby - pay
        val dz = pbz - paz
        val dd = dx * dx + dy * dy + dz * dz
        val t = if (dd > 0.0) (-(pax * dx + pay * dy + paz * dz) / dd).coerceIn(0.0, 1.0) else 0.0
        val cx = pax + dx * t
        val cy = pay + dy * t
        val cz = paz + dz * t
        val least = sqrt(cx * cx + cy * cy + cz * cz) - sphere.radius
        val most = sqrt(maxOf(pax * pax + pay * pay + paz * paz, pbx * pbx + pby * pby + pbz * pbz)) - sphere.radius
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

/** Counted work inside [Piercings]: never timed. */
internal object PiercingWork {
    @Volatile
    var faceEdgeScans = 0L
        private set

    fun faceEdgeScanned() {
        faceEdgeScans++
    }
}

/**
 * Which shell each face of [body] lies in, by number: the body's own numbering ([dittocad.kernel.topology.Shelled]),
 * carried where only the faces near [fresh] ones are asked. A single shell needs no lookup.
 */
internal fun shellsOf(body: Body, fresh: Collection<Face>?): ((Face) -> Int)? {
    if (fresh != null) {
        val shells = body.shelledHeld.value
        return if (shells.count <= 1) null else shells::shellOf
    }
    val shells = body.shells
    if (shells.size <= 1) return null
    val of = LinkedHashMap<Face, Int>()
    shells.forEachIndexed { index, shell -> shell.forEach { of[it] = index } }
    return of::getValue
}

// Plane distance is monotone in each coordinate. Both extremes must pass the same clearance as a crossing.
private fun Aabb.canPierce(surface: Surface, margin: Double): Boolean {
    if (surface !is Plane) return !misses(surface, this, this, margin)
    val n = surface.frame.z
    fun extreme(high: Boolean) = surface.signedDistance(
        if (high == (n.x >= 0.0)) maxX else minX,
        if (high == (n.y >= 0.0)) maxY else minY,
        if (high == (n.z >= 0.0)) maxZ else minZ,
    )
    return !(extreme(true) <= margin || extreme(false) >= -margin)
}
