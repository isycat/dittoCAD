package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody

/**
 * The ends of an outside edge's chamfer where one of its faces stops at a kink and the other goes on along the next edge to
 * a wall, as a tooth's flank does past the bevel of its tip to the tooth's root. The bevel is cut on there along the line the
 * two surfaces go on to share, through whatever the solid still holds of it, and ends on that wall.
 */
internal class KinkedEnds(private val ctx: CarriedChamferContext) {
    private val fit = ctx.fit

    /** The wall the chamfer goes on to past an end, and how far on it is carried to reach it all across. */
    private class Ahead(val wall: Face, val reach: Double)

    private val ahead: Map<Vertex, Ahead> by lazy {
        val ends = listOf(ctx.edge.startVertex, ctx.edge.endVertex)
        if (!ctx.convex || ctx.edge.isClosed || ends.any { ctx.nextFrom(it) != null }) return@lazy emptyMap()
        ends.filter(ctx::isFree).mapNotNull { end -> aheadOf(end)?.let { end to it } }.toMap()
    }

    val isEmpty: Boolean get() = ahead.isEmpty()

    /** How far the cut goes on past [end]; null where it goes on to no wall. */
    fun reachAt(end: Vertex): Double? = ahead[end]?.reach

    /** [tool] kept clear of the walls the chamfer ends on. */
    fun kept(tool: Body): Body = ahead.values.map(Ahead::wall).distinct().fold(tool) { left, wall ->
        val whole = WholeRound.solid(wall.surface, left, "${ctx.name}.past", fit)
        (if (wall.forward) Booleans.subtract(left, whole, fit) else Booleans.intersect(left, whole, fit)).orFail()
    }

    /** [made] with each wall the cut laid more of bare called what it was. */
    fun named(made: Body): Body = ahead.values.map { it.wall.name }.distinct().fold(made) { body, name ->
        val wall = body.facesAnswering(name).singleOrNull()?.takeIf { it.name != name } ?: return@fold body
        carriedBody(body, mapOf(wall to listOf(Face(wall.surface, wall.forward, wall.loops, name, wall.origins))), emptyList())
    }

    private fun aheadOf(end: Vertex): Ahead? {
        val out = -ctx.edge.awayFrom(end)
        val next = (ctx.first.edges + ctx.second.edges).filter { it !== ctx.edge && it.otherVertex(end) != null }
            .maxByOrNull { it.awayFrom(end) dot out } ?: return null
        val far = checkNotNull(next.otherVertex(end))
        val beside = ctx.body.facesOn(next)
        val reach = end.position.distanceTo(next.midpoint) + next.midpoint.distanceTo(far.position) + 2 * ctx.size
        return ctx.body.facesAt[far].orEmpty().filter { wall ->
            val outside = { by: Double -> wall.surface.signedDistance(end.position + out * by) * if (wall.forward) 1.0 else -1.0 }
            beside.none { it === wall } && WholeRound.stands(wall.surface) && outside(0.0) > fit.linear && outside(reach) < 0.0
        }.singleOrNull()?.let { Ahead(it, reach) }
    }
}
