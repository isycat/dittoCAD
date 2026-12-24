package dittocad.kernel.blend

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * Those of [edges] of [body] that [made], a blend of them, still has as they were, between the same two faces: no blend
 * was made along them.
 */
internal fun leftSharp(body: Body, edges: List<Edge>, made: Body, tolerance: Tolerance): List<Edge> {
    val between = edges.filter { body.facesOn(it).size == 2 }.groupBy { edge -> body.facesOn(edge).map { it.name }.toSet() }
    return between.flatMap { (faces, asked) ->
        val beside = made.facesAnswering(faces.last()).flatMapTo(LinkedHashSet()) { it.edges }
        val standing = made.facesAnswering(faces.first()).flatMap { it.edges }.filter { it in beside }
        asked.filter { edge -> standing.any { it === edge || it.liesOn(edge, tolerance) } }
    }
}

/** Whether this edge runs from the same corner to the same corner as [other], through its middle. */
private fun Edge.liesOn(other: Edge, tolerance: Tolerance): Boolean = midpoint.distanceTo(other.midpoint) <= tolerance.linear &&
    listOf(startVertex, endVertex).all { end ->
        listOf(other.startVertex, other.endVertex).any { it.position.distanceTo(end.position) <= tolerance.linear }
    }

internal fun staysInside(body: Body, result: Body, tolerance: Tolerance): Boolean {
    if (result.isEmpty) return false
    val was = body.extent
    val margin = tolerance.linear + body.strayMost
    val added = result.descent?.takeIf { it.from === body.answers }?.added
    val edgesAsked = added?.flatMap { it.edges }?.distinct() ?: result.edges
    val verticesAsked = added?.let { edgesAsked.flatMap { listOf(it.startVertex, it.endVertex) }.distinct() } ?: result.vertices
    return verticesAsked.all { was.contains(it.position, margin) } && edgesAsked.all { was.contains(it.midpoint, margin) }
}

/**
 * Whether the faces [result] made, a blend past the whole of a face of [body], meet only faces about the two faces
 * [first] and [second] beside its edge: those at their corners. Split pieces of [body]'s own faces carry their
 * original face names in [Face.origins] and are not treated as new blend faces.
 */
internal fun staysBy(body: Body, result: Body, first: Face, second: Face): Boolean {
    val about = listOf(first, second).flatMapTo(LinkedHashSet()) { face ->
        val corners = face.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        face.edges.flatMap { body.facesOn(it) }.flatMap { it.edges }
            .filter { it.startVertex in corners || it.endVertex in corners }
            .flatMap { body.facesOn(it) }
            .map { it.name }
    }
    val fromBody = { other: Face -> body.faceNamed(other.name) != null || other.origins.any { body.faceNamed(it) != null } }
    val near = { other: Face -> other.name in about || other.origins.any(about::contains) }
    val added = result.descent?.takeIf { it.from === body.answers }?.added ?: result.faces.filterNot(fromBody)
    return added.all { blend -> blend.edges.flatMap { result.facesOn(it) }.all { !fromBody(it) || near(it) } }
}

/**
 * Whether a blend whose edge on [face] would lie [setback] from [edge], past the whole face, may run on onto a face
 * beyond it instead: one across an edge of [face] that does not touch [edge] (or any other edge of [face] on a two-
 * or three-edge face), at least that wide, as a blend passes a strip narrower than its size.
 */
internal fun restsBeyond(body: Body, edge: Edge, face: Face, setback: Double): Boolean {
    val ends = setOf(edge.startVertex, edge.endVertex)
    val across = face.edges.filter { it.startVertex !in ends && it.endVertex !in ends }.ifEmpty {
        face.edges.filter { it !== edge }
    }
    return across.flatMap { body.facesOn(it) }.any { it !== face && it.bounds.size.length >= setback }
}

/**
 * Whether [edges] are straight and every face at them and round their ends is a plane: there the sweep meets a
 * chamfer of two distances by the planes of the chamfers at each corner, each face cut back by its own distance.
 */
internal fun amongPlanes(body: Body, edges: List<Edge>): Boolean {
    val picked = edges.toCollection(LinkedHashSet())
    val ends = edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
    return edges.all { it.curve is Line } && body.faces.all { face ->
        face.surface is Plane || face.edges.none { edge -> edge in picked || edge.startVertex in ends || edge.endVertex in ends }
    }
}

/** What a blend is refused with whose edge runs on smoothly into one that is not blended. */
internal const val RUNS_ON_UNBLENDED = "a blend ending where its edge runs on smoothly into an edge not blended is not built yet"

/** How the refusal of a blend ends whose cutter runs on past the edge's end into the solid. */
internal const val NOTCHES = "runs on past the edge's end into the solid there, and would cut a notch into it"

/**
 * Whether this refusal of a blend may come of edges a file keeps loosely, as where faces meant to meet at a corner miss
 * each other there: not one of a size no solid has room for, nor one of the way the solid runs on past the edge's ends.
 */
internal fun Failure.isOfLooseEdges(): Boolean =
    kind != FailureKind.INVALID_INPUT && message != RUNS_ON_UNBLENDED && !message.endsWith(NOTCHES)
