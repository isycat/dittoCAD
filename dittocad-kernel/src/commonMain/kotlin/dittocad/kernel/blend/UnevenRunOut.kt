package dittocad.kernel.blend

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.localUses

/**
 * [section], a chamfer of two distances, as it is swept along [edges] of one flat face where an arc among them runs on smoothly
 * into an edge not picked: so it runs out along that edge as an even one does ([FadedEnd]), where a cut would stop flat. It
 * takes one distance on the flat face all along. Null where no arc runs on so, the arc has no room for the distance on
 * the flat face, or the edges take unlike distances there.
 */
internal fun Section.Flat.runningOut(body: Body, edges: List<Edge>, tolerance: Tolerance): Section.Flat? {
    val plane = edges.map { edge -> body.facesOn(edge).filter { it.surface is Plane } }.reduceOrNull { a, b -> a.filter(b::contains) }
        ?.singleOrNull() ?: return null
    val facing = edges.map { edge -> facing(plane, body.facesOn(edge).single { it !== plane }) }.distinct().singleOrNull() ?: return null
    val arcs = edges.mapNotNull { edge ->
        if (edge.isClosed) return@mapNotNull null
        val uses = body.localUses(edge)
        if (Rim.fits(edge, uses, tolerance)) Rim(edge, uses, facing, "", tolerance) else null
    }
    return facing.takeIf { arcs.none { it.swallows || it.closesToApex } && arcs.any { arc -> body.runsOnPast(arc.edge, edges) } }
}

/** Whether [arc] runs on smoothly at one of its ends into an edge not among [picked]. */
private fun Body.runsOnPast(arc: Edge, picked: List<Edge>): Boolean = listOf(arc.startVertex, arc.endVertex).any { end ->
    edgesEnding(end).any { it !in picked && runOnAt(arc, it, end) }
}
