package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.NearEdit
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
 * Whether this, made of [body] by a blend of [edges], keeps every other piece of an edge one of them is a piece of ([splitAt]):
 * a blend of one piece ends at the split, however plain the end it is left with there.
 */
internal fun Body.keepsOtherPieces(body: Body, edges: List<Edge>, tolerance: Tolerance): Boolean {
    val fit = tolerance.over(body).linear
    return body.otherPieces(edges, tolerance).all { piece -> this.edges.any { it.distanceTo(piece.midpoint) <= fit } }
}

private fun Body.otherPieces(edges: List<Edge>, tolerance: Tolerance): List<Edge> = edges.filterNot(Edge::isClosed).flatMap { edge ->
    listOf(edge.startVertex, edge.endVertex).flatMap { at -> edgesEnding(at).filter { it !in edges && splitAt(edge, it, at, tolerance) } }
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

/**
 * This body with each edge that ends where one of [edges] does, on one side of it, and is split a little further on
 * ([Vertex] with two edges on the same two faces) joined with the piece after it: a fillet or chamfer wide enough to reach past
 * the split then ends on one edge there. Null where there is none.
 */
internal fun Body.withSidesJoined(edges: List<Edge>, tolerance: Tolerance): Body? {
    val fit = tolerance.over(this).linear
    var made = this
    while (true) made = made.sideJoined(edges, fit) ?: break
    return made.takeIf { it !== this }
}

/** What [make] makes of this edit of [edges]; refused for a liftable reason, what it makes with the edges they end on in one piece each ([withSidesJoined]). */
internal fun NearEdit.orWithSidesJoined(edges: List<Edge>, make: (NearEdit) -> Outcome<Body>): Outcome<Body> {
    val made = make(this)
    val whole = if (made is Outcome.Failed && made.failure.isLiftableBySideJoin()) body.withSidesJoined(edges, tolerance) else null
    return whole?.let {
        BlendWork.sideJoinRetry()
        make(NearEdit(it, tolerance, emptyMap())) as? Outcome.Done
    } ?: made
}

private fun Body.sideJoined(edges: List<Edge>, fit: Double): Body? {
    val ends = edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
    val (first, vertex, second) = ends.asSequence().flatMap { end -> edgesEnding(end).asSequence().map { it to end } }
        .firstNotNullOfOrNull { (side, end) ->
            val far = side.otherVertex(end)?.takeIf { it !in ends && side !in edges } ?: return@firstNotNullOfOrNull null
            val next = edgesEnding(far).takeIf { it.size == 2 }?.single { it !== side } ?: return@firstNotNullOfOrNull null
            val alike = facesOn(side).size == 2 && facesOn(side).toSet() == facesOn(next).toSet() && next.otherVertex(far) !== end
            Triple(side, far, next).takeIf { alike }
        } ?: return null
    val whole = joined(first, second, vertex, fit)
    return carriedBody(
        this,
        facesOn(first).associateWith { face -> listOf(face.withLoops(face.loops.map { it.through(first, second, whole) })) },
        emptyList(),
    )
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
