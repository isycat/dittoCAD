package dittocad.kernel.blend

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/**
 * The ends of an inside edge past which the flat face beside it rounds off and falls away, while the other side bends on into
 * a flat face: there is nothing further on for a bevel to land on, so it goes on down to the round and ends flush with that flat face.
 */
internal class FallenEnds(private val ctx: CarriedChamferContext) {
    /** The flat face [wall] a bevel ends flush with, and the [floor] that falls away before it. */
    private class Fall(val wall: Face, val floor: Face)

    private val falls: List<Fall> by lazy {
        val edge = ctx.edge
        if (ctx.convex || edge.isClosed) return@lazy emptyList()
        listOf(edge.startVertex, edge.endVertex).mapNotNull(::fallAt).takeIf { all -> all.map(Fall::floor).distinct().size == 1 }.orEmpty()
    }

    val walls: List<Face> get() = falls.map(Fall::wall)

    private fun fallAt(end: Vertex): Fall? {
        val next = ctx.nextFrom(end) ?: return null
        val floor = listOf(ctx.first, ctx.second).singleOrNull { it.surface is Plane && it !in ctx.body.facesOn(next) } ?: return null
        val after = next.otherVertex(end)?.let { ctx.onwardFrom(next, it) } ?: return null
        return ctx.body.facesOn(after).singleOrNull { it.surface is Plane && it !in ctx.body.facesOn(next) }?.let { Fall(it, floor) }
    }

    /** [section] of the wedge with its bevel run on a chamfer's size past the floor, and its back as far under it. */
    fun under(section: Triple<Vec3, Vec3, Vec3>): Triple<Vec3, Vec3, Vec3> {
        val floor = falls.first().floor
        val (one, other, back) = section
        val along = (other - one).normalized() * ctx.size
        val into = -floor.normalAt(one) * ctx.size
        return if (floor === ctx.first) Triple(one - along, other, back + into) else Triple(one, other + along, back + into)
    }
}
