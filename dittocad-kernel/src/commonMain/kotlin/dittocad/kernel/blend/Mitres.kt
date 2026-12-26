package dittocad.kernel.blend

import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/**
 * The corners where two of [edges] of this body meet and their fillets of one radius simply cross: three planes on three
 * outside edges, the third not picked. Each fillet there runs on past the corner and leaves what the other leaves too, so
 * each may be cut away alone. None where any two of [edges] meet at another kind of corner.
 */
internal fun Body.mitresOf(edges: List<Edge>): Set<Vertex> {
    val met = edges.meetings()
    return met.keys.takeIf { corners -> corners.all { met[it] == 2 && edgesEnding(it).size == 2 + 1 && isOutsideCorner(it) } }.orEmpty()
}

/** Where the wedges of [edges] of this body, cut away one by one, end against each other: at [steps], and where two meet but at [mitresOf]. */
internal fun Body.jointsOf(edges: List<Edge>, steps: Set<Vertex>): Set<Vertex> = edges.meetings().keys - mitresOf(edges) + steps

/** The vertices where more than one of these ends, with how many do. */
private fun List<Edge>.meetings(): Map<Vertex, Int> =
    filterNot(Edge::isClosed).flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount().filterValues { it > 1 }

/** Whether planes alone meet at [vertex], in outside edges alone. */
private fun Body.isOutsideCorner(vertex: Vertex): Boolean {
    val (faces, edges) = facesAt[vertex].orEmpty() to edgesEnding(vertex)
    return faces.size == edges.size && faces.all { it.surface is Plane } &&
        edges.all { edge -> facesOn(edge).let { it.size == 2 && convexAlong(edge, it) } }
}

/** Whether [faces], the two beside [edge], meet in a convex crease: the second turns away from the first's side of it. */
internal fun convexAlong(edge: Edge, faces: List<Face>): Boolean {
    val at = edge.midpoint
    val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
    val first = faces.single { face -> face.loops.any { loop -> loop.coedges.any { it.edge === edge && it.forward } } }
    val second = faces.single { it !== first }
    return ((first.normalAt(at) cross tangent) dot second.normalAt(at)) < 0.0
}
