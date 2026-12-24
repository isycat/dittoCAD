package dittocad.kernel.blend

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge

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
