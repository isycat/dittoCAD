package dittocad.viewport

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI

/** Something picked that a least distance is measured to: a point, an edge within its ends, or a face within its bounds. */
sealed interface Reach {
    data class Point(val at: Vec3) : Reach

    data class OfEdge(val edge: Edge) : Reach

    /** A face, with its display [mesh] where the scene has one, to start the search from. */
    data class OfFace(val face: Face, val mesh: FaceMesh?) : Reach
}

/**
 * The least distance between [a] and [b], from a point of [a] to a point of [b], found as [nearestOf] finds it between
 * two faces: from the nearest pair of their coarse shapes (a face's mesh, an edge's polyline, a point), points are moved
 * in turn to the nearest point of each, its surface, curve, edges or corners, until they settle, each on what it is
 * of. Where none settles it is the coarse shapes' distance, within [meshTolerance] of the exact one.
 */
fun nearestBetween(a: Reach, b: Reach, meshTolerance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Nearest {
    val forward = a.samples().map { p -> p to b.coarseFoot(p) }
    val backward = b.samples().map { q -> a.coarseFoot(q) to q }
    val (from, to) = (forward + backward).minBy { (p, q) -> p.distanceTo(q) }
    val coarse = from.distanceTo(to)
    val settled = a.places(from).flatMap { onA -> b.places(to).mapNotNull { onB -> settle(onA, onB, from) } }
        .filter { (p, q) -> a.holds(p, tolerance) && b.holds(q, tolerance) && p.distanceTo(q) <= coarse + 2 * meshTolerance }
        .minByOrNull { (p, q) -> p.distanceTo(q) }
    return settled?.let { (p, q) -> Nearest(p.distanceTo(q), p, q, exact = true) } ?: Nearest(coarse, from, to, exact = false)
}

/** Points of it to start from: the point; along the edge; the face's mesh, else along its edges. */
private fun Reach.samples(): List<Vec3> = when (this) {
    is Reach.Point -> listOf(at)
    is Reach.OfEdge -> along(edge)
    is Reach.OfFace -> mesh?.positions ?: face.edges.flatMap(::along)
}

/** The point of its coarse shape nearest [p]. */
private fun Reach.coarseFoot(p: Vec3): Vec3 = when (this) {
    is Reach.Point -> at
    is Reach.OfEdge -> along(edge).zipWithNext { s, e -> closestOnSegment(p, s, e) }.minBy { it.distanceTo(p) }
    is Reach.OfFace -> mesh?.let { m ->
        (m.triangles.indices step 3).map { t ->
            closestOnTriangle(p, m.positions[m.triangles[t]], m.positions[m.triangles[t + 1]], m.positions[m.triangles[t + 2]])
        }.minByOrNull { it.distanceTo(p) }
    } ?: face.edges.flatMap { edge -> along(edge).zipWithNext { s, e -> closestOnSegment(p, s, e) } }.minBy { it.distanceTo(p) }
}

/** Where on it a nearest point near [near] may lie, each as the nearest point of it to a point. */
private fun Reach.places(near: Vec3): List<(Vec3) -> Vec3> = when (this) {
    is Reach.Point -> listOf { _ -> at }
    is Reach.OfEdge -> listOf(footWithin(edge), { _ -> edge.startVertex.position }, { _ -> edge.endVertex.position })
    is Reach.OfFace -> placesOn(face, near)
}

/** Whether [p] lies on it: a face's point within its bounds; a point or an edge's foot always does. */
private fun Reach.holds(p: Vec3, tolerance: Tolerance): Boolean = when (this) {
    is Reach.OfFace -> on(face, p, tolerance)
    is Reach.Point, is Reach.OfEdge -> true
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

// An edge's coarse shape is a polyline of this many pieces.
private const val EDGE_STEPS = 32
private const val FULL_TURN = 2 * PI
