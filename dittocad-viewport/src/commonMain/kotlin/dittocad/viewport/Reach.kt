package dittocad.viewport

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI

/**
 * Something picked that a least distance is measured to: a point, an edge within its ends, a face within its bounds, or
 * construction geometry without bounds, a line (or a ray from its origin) or a plane.
 */
sealed interface Reach {
    data class Point(val at: Vec3) : Reach

    data class OfEdge(val edge: Edge) : Reach

    /** A face, with its display [mesh] where the scene has one, to start the search from. */
    data class OfFace(val face: Face, val mesh: FaceMesh?) : Reach

    /** The line through [origin] along the unit [direction]; a [ray] runs from [origin] along [direction] only. */
    data class OfLine(val origin: Vec3, val direction: Vec3, val ray: Boolean = false) : Reach

    /** The plane through [origin] square to the unit [normal]. */
    data class OfPlane(val origin: Vec3, val normal: Vec3) : Reach

    /**
     * [reach], of a placed volume, where [placement] carries it ([SceneBody.placement]): read through the placement,
     * the volume and its mesh never copied for it.
     */
    data class Placed(val reach: Reach, val placement: Transform) : Reach

    companion object {
        /** [reach] where [placement] carries it: itself where [placement] is null. */
        fun placed(reach: Reach, placement: Transform?): Reach = placement?.let { Placed(reach, it) } ?: reach
    }
}

/**
 * The least distance between [a] and [b], from a point of [a] to a point of [b], found as [nearestOf] finds it between
 * two faces: from the nearest pair of their coarse shapes (a face's mesh, an edge's polyline, a point), points are moved
 * in turn to the nearest point of each, its surface, curve, edges or corners, until they settle, each on what it is
 * of. Where none settles it is the coarse shapes' distance, within [meshTolerance] of the exact one.
 */
fun nearestBetween(a: Reach, b: Reach, meshTolerance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Nearest {
    if (a.unbounded && b.unbounded) return unboundedNearest(a.bare(), b.bare())
    val forward = a.samples().map { p -> p to b.coarseFoot(p) }
    val backward = b.samples().map { q -> a.coarseFoot(q) to q }
    val (from, to) = (forward + backward).minBy { (p, q) -> p.distanceTo(q) }
    val coarse = from.distanceTo(to)
    val settled = a.places(from).flatMap { onA -> b.places(to).mapNotNull { onB -> settle(onA, onB, from) } }
        .filter { (p, q) -> a.holds(p, tolerance) && b.holds(q, tolerance) && p.distanceTo(q) <= coarse + 2 * meshTolerance }
        .minByOrNull { (p, q) -> p.distanceTo(q) }
    return settled?.let { (p, q) -> Nearest(p.distanceTo(q), p, q, exact = true) } ?: Nearest(coarse, from, to, exact = false)
}

/** Whether it has no bounds to sample, a construction line or plane, and is reached only by its feet. */
private val Reach.unbounded: Boolean get() = this is Reach.OfLine || this is Reach.OfPlane || (this is Reach.Placed && reach.unbounded)

/** A line or a plane where it is placed, as one of its own: a line's or a plane's origin and direction carried. */
private fun Reach.bare(): Reach = when (this) {
    is Reach.Placed -> when (val inner = reach.bare()) {
        is Reach.OfLine -> inner.copy(origin = placement.point(inner.origin), direction = placement.direction(inner.direction))
        is Reach.OfPlane -> Reach.OfPlane(placement.point(inner.origin), placement.direction(inner.normal))
        else -> this
    }
    else -> this
}

/** The point of a line or a plane nearest [p], exactly. */
private fun Reach.footOf(p: Vec3): Vec3 = when (this) {
    is Reach.OfLine -> origin + direction * ((p - origin) dot direction).let { if (ray) maxOf(it, 0.0) else it }
    is Reach.OfPlane -> p - normal * ((p - origin) dot normal)
    is Reach.Point -> at
    is Reach.OfEdge, is Reach.OfFace -> error("an edge or a face has bounds")
    is Reach.Placed -> placement.point(reach.footOf(placement.inverse().point(p)))
}

/**
 * The least distance between two lines or planes, exactly: lines that cross or run skew from their nearest points,
 * parallel ones from one's origin; a line and a plane where it runs along it, else where it meets it; planes where they
 * are parallel, else where they meet, at no distance.
 */
private fun unboundedNearest(a: Reach, b: Reach): Nearest {
    val (from, to) = when {
        a is Reach.OfPlane && b is Reach.OfPlane -> planesNearest(a, b)
        a is Reach.OfLine && b is Reach.OfLine -> linesNearest(a, b)
        a is Reach.OfLine && b is Reach.OfPlane -> lineAndPlane(a, b)
        else -> lineAndPlane(b as Reach.OfLine, a as Reach.OfPlane).let { (p, q) -> q to p }
    }
    return Nearest(from.distanceTo(to), from, to, exact = true)
}

// The nearest points of two planes: one's origin and its foot on the other where they are parallel, else where they meet.
private fun planesNearest(a: Reach.OfPlane, b: Reach.OfPlane): Pair<Vec3, Vec3> =
    if (parallel(a.normal, b.normal)) a.origin to b.footOf(a.origin) else meeting(a, b)

// A point on both of two planes that are not parallel, at no distance.
private fun meeting(a: Reach.OfPlane, b: Reach.OfPlane): Pair<Vec3, Vec3> {
    val along = a.normal cross b.normal
    val point = ((b.normal * (a.normal dot a.origin) - a.normal * (b.normal dot b.origin)) cross along) / (along dot along)
    return point to point
}

// The nearest points of [line] and [plane]: its origin and its foot where it runs along the plane; else where a line
// meets it, or a ray that runs away from it, from its origin.
private fun lineAndPlane(line: Reach.OfLine, plane: Reach.OfPlane): Pair<Vec3, Vec3> {
    val across = line.direction dot plane.normal
    if (kotlin.math.abs(across) <= PARALLEL) return line.origin to plane.footOf(line.origin)
    val t = ((plane.origin - line.origin) dot plane.normal) / across
    val at = line.origin + line.direction * (if (line.ray) maxOf(t, 0.0) else t)
    return at to plane.footOf(at)
}

// The nearest points of two lines or rays: from the lines' own nearest points, a ray's kept to its side of its origin
// and the other's foot found again from it.
private fun linesNearest(a: Reach.OfLine, b: Reach.OfLine): Pair<Vec3, Vec3> {
    val across = a.direction cross b.direction
    val square = across dot across
    if (square <= PARALLEL) return a.origin.let { p -> p to b.footOf(p) }.let { (p, q) -> a.footOf(q) to q }
    val between = b.origin - a.origin
    val s = (between cross b.direction) dot across / square
    val p = a.footOf(a.origin + a.direction * s)
    val q = b.footOf(p)
    return a.footOf(q) to q
}

private fun parallel(a: Vec3, b: Vec3) = (a cross b).length <= PARALLEL

/** Points of it to start from: the point; along the edge; the face's mesh, else along its edges. */
private fun Reach.samples(): List<Vec3> = when (this) {
    is Reach.Point -> listOf(at)
    is Reach.OfLine, is Reach.OfPlane -> emptyList()
    is Reach.OfEdge -> along(edge)
    is Reach.OfFace -> mesh?.positions ?: face.edges.flatMap(::along)
    is Reach.Placed -> reach.samples().map(placement::point)
}

/** The point of its coarse shape nearest [p]. */
private fun Reach.coarseFoot(p: Vec3): Vec3 = when (this) {
    is Reach.Point -> at
    is Reach.OfLine, is Reach.OfPlane -> footOf(p)
    is Reach.OfEdge -> along(edge).zipWithNext { s, e -> closestOnSegment(p, s, e) }.minBy { it.distanceTo(p) }
    is Reach.OfFace -> mesh?.let { m ->
        (m.triangles.indices step 3).map { t ->
            closestOnTriangle(p, m.positions[m.triangles[t]], m.positions[m.triangles[t + 1]], m.positions[m.triangles[t + 2]])
        }.minByOrNull { it.distanceTo(p) }
    } ?: face.edges.flatMap { edge -> along(edge).zipWithNext { s, e -> closestOnSegment(p, s, e) } }.minBy { it.distanceTo(p) }
    is Reach.Placed -> placement.point(reach.coarseFoot(placement.inverse().point(p)))
}

/** Where on it a nearest point near [near] may lie, each as the nearest point of it to a point. */
private fun Reach.places(near: Vec3): List<(Vec3) -> Vec3> = when (this) {
    is Reach.Point -> listOf { _ -> at }
    is Reach.OfEdge -> listOf(footWithin(edge), { _ -> edge.startVertex.position }, { _ -> edge.endVertex.position })
    is Reach.OfFace -> placesOn(face, near)
    is Reach.OfLine, is Reach.OfPlane -> listOf(::footOf)
    is Reach.Placed -> placement.inverse().let { back ->
        reach.places(back.point(near)).map { on -> { p: Vec3 -> placement.point(on(back.point(p))) } }
    }
}

/** Whether [p] lies on it: a face's point within its bounds; a point or an edge's foot always does. */
private fun Reach.holds(p: Vec3, tolerance: Tolerance): Boolean = when (this) {
    is Reach.OfFace -> on(face, p, tolerance)
    is Reach.Point, is Reach.OfEdge, is Reach.OfLine, is Reach.OfPlane -> true
    is Reach.Placed -> reach.holds(placement.inverse().point(p), tolerance)
}

/** The point of [edge] between its ends nearest a point: its curve's foot where that lies within them, else the nearer end. */
private fun footWithin(edge: Edge): (Vec3) -> Vec3 = { p ->
    val t = edge.curve.parameter(p)
    val (low, high) = minOf(edge.start, edge.end) to maxOf(edge.start, edge.end)
    val round = edge.curve is Circle || edge.curve is Ellipse
    val within = when {
        edge.isClosed -> t
        round -> listOf(t, t + FULL_TURN, t - FULL_TURN).firstOrNull { it in low..high }
        else -> t.takeIf { it in low..high }
    }
    within?.let(edge.curve::point) ?: listOf(edge.startVertex.position, edge.endVertex.position).minBy { it.distanceTo(p) }
}

private fun along(edge: Edge): List<Vec3> = (0..EDGE_STEPS).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / EDGE_STEPS) }

// Directions whose cross product is this short are parallel.
private const val PARALLEL = 1e-12

// An edge's coarse shape is a polyline of this many pieces.
private const val EDGE_STEPS = 32
private const val FULL_TURN = 2 * PI
