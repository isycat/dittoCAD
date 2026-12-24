package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops

/** A body whose edges a file wrote in pieces are one edge each, and the [edges] there of those asked for. */
internal class JoinedPieces(val body: Body, val edges: List<Edge>)

/**
 * Whether [one] and [other] are pieces of one edge split at [vertex]: nothing else ends there, and both lie between the
 * same two faces, which cross there and leave a corner along each piece ([smoothAlong]), so where they meet runs on
 * smoothly whatever curve the file laid along each piece. Faces that run on into each other tell no such way.
 */
internal fun Body.splitAt(one: Edge, other: Edge, vertex: Vertex, tolerance: Tolerance = Tolerance.DEFAULT): Boolean {
    val sides = facesOn(one)
    if (sides.size != 2 || sides.toSet() != facesOn(other).toSet() || edgesEnding(vertex).toSet() != setOf(one, other)) return false
    return (sides[0].normalAt(vertex.position) cross sides[1].normalAt(vertex.position)).length > SMOOTH &&
        listOf(one, other).none { smoothAlong(it, sides[0], sides[1], tolerance) }
}

/**
 * This body with the pieces among [edges] that a file split one edge into ([splitAt]) joined into one again, its curve
 * laid through theirs as nearly as the file's own edges lie on their faces: a blend's end beside a split is then the
 * edge's end, whose corner tells how it ends. Null where there is no such split between faces that cross.
 */
internal fun Body.withPiecesJoined(edges: List<Edge>, tolerance: Tolerance): JoinedPieces? {
    val fit = tolerance.over(this).linear
    var made = JoinedPieces(this, edges)
    while (true) made = made.once(tolerance, fit) ?: break
    return made.takeIf { it.body !== this }
}

private fun JoinedPieces.once(tolerance: Tolerance, fit: Double): JoinedPieces? {
    val split = edges.asSequence().filterNot(Edge::isClosed).flatMap { listOf(Split(it, it.startVertex), Split(it, it.endVertex)) }
        .firstNotNullOfOrNull { (edge, vertex) ->
            val next = edges.firstOrNull { it !== edge && it.otherVertex(vertex) != null }
            next?.takeIf { it.otherVertex(vertex) !== edge.otherVertex(vertex) && body.splitAt(edge, it, vertex, tolerance) }
                ?.let { Triple(edge, vertex, it) }
        } ?: return null
    val (first, vertex, second) = split
    val whole = joined(first, second, vertex, fit)
    val changed = body.facesOn(first).associateWith { face -> listOf(face.withLoops(face.loops.map { it.through(first, second, whole) })) }
    return JoinedPieces(carriedBody(body, changed, emptyList()), edges.filter { it !== first && it !== second } + whole)
}

private data class Split(val edge: Edge, val vertex: Vertex)

/** One edge from [first]'s far end to [vertex], and on along [second]. */
private fun joined(first: Edge, second: Edge, vertex: Vertex, fit: Double): Edge {
    val pieces = listOf(first to (first.endVertex === vertex), second to (second.startVertex === vertex))
    val split = first.end - first.start
    val reach = split + (second.end - second.start)

    // Each piece keeps its own parameter's pace, run backwards where its edge does.
    fun <T> on(t: Double, read: (Edge, Double, Double) -> T): T {
        val (piece, ahead) = pieces[if (t <= split) 0 else 1]
        val along = if (t <= split) t else t - split
        return if (ahead) read(piece, piece.start + along, 1.0) else read(piece, piece.end - along, -1.0)
    }
    val point = { t: Double -> on(t) { edge, at, _ -> edge.curve.point(at) } }
    val derivative = { t: Double -> on(t) { edge, at, way -> edge.curve.derivative(at) * way } }
    val curve = hermitesThrough(
        listOf<
            Pair<
                (
                    Double,
                ) -> Vec3,
                (Double) -> Vec3,
                >,
            >(point to derivative),
        0.0,
        reach,
        fit,
        listOf(split),
    ).single()
    return Edge(curve, 0.0, reach, checkNotNull(first.otherVertex(vertex)), checkNotNull(second.otherVertex(vertex)))
}

/** This loop with its uses of [first] and [second], one after the other, one use of [whole], which runs from [first]'s far end. */
private fun Loop.through(first: Edge, second: Edge, whole: Edge): Loop = Loop(
    coedges.mapNotNull { use ->
        if (use.edge !== first) return@mapNotNull use.takeIf { it.edge !== second }
        val begins = if (use.startVertex === whole.startVertex) use.startVertex else use.endVertex
        Coedge(whole, begins === use.startVertex)
    },
)
