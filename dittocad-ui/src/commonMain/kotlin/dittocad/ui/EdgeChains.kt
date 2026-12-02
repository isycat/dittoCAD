package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.EdgeChains
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart

/**
 * The edges a double click on [start] selects, its chain of linked edges (owner, 2026-11-16, and the Wabeco round
 * table's rim, 2026-11-18), as [EdgeChains.chainOf] finds it, which a blend made of the chain finds again on the body
 * the features before it leave (report 642): from each end, on through the corner to the edge of [edges] there that carries on
 * smoothly, turning less than [smooth] radians, as the arcs of a circle a file wrote in pieces do; where none does, to
 * the edge that turns least of those that bound the reference face and leave the corner within [limit] radians of its
 * plane there; until none does or the chain closes. A seam, an edge with one face on both its sides, is never taken.
 * The reference face is [reference] where it bounds the edge (one selected before), else the face [under] the pointer
 * where it bounds the edge, else the edge's face whose outside the view, looking along [facing], sees most squarely at
 * the edge's middle, never one turned away from it: a box's top loop is one chain, which the upright edges leave, and a
 * rim in arcs is its whole circle, which the edges down the wall between them leave. The chain is walked where the
 * solid stands, the face seen most squarely chosen where it is drawn.
 */
@OptIn(InPart::class)
fun edgeChain(
    start: Pickables.Drawn,
    edges: List<Pickables.Drawn>,
    reference: FaceKey?,
    facing: Vec3,
    under: FaceKey? = null,
    limit: Double = EdgeChains.CHAIN_LIMIT,
    smooth: Double = EdgeChains.SMOOTH_LIMIT,
): List<EdgeKey> {
    val face = chainReference(start, reference, under, facing) ?: return listOf(start.key)
    val drawn = edges.filter { it.key.body == start.key.body }.associateBy { it.key.edge }
    val faces = drawn.values.flatMap { drawnEdge -> drawnEdge.faces.map { it.face } }.distinct()
    return EdgeChains.chainOf(faces, start.key.edge, face.face, limit, smooth).mapNotNull { drawn[it]?.key }
}

/**
 * The face whose plane a chain from [start] keeps to: [reference] where it bounds the edge (one selected before), else
 * the face [under] the pointer where it bounds the edge, else the edge's face whose outside the view, looking along
 * [facing], sees most squarely at the edge's middle; null for an edge with none.
 */
private fun chainReference(start: Pickables.Drawn, reference: FaceKey?, under: FaceKey?, facing: Vec3): FaceKey? {
    val middle = start.key.midpoint
    return reference?.takeIf { it in start.faces } ?: under?.takeIf { it in start.faces }
        ?: start.faces.maxByOrNull { it.normalAt(middle).normalized() dot facing }
}
