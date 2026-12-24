package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * The ends of an inside edge's chamfer where a side rounds off into a flat nose, as a rib's does, and the edge goes on
 * round it unpicked: the bevel goes straight on past the round, on in under it, and ends flush with the nose.
 */
internal class RibNoses(private val ctx: CarriedChamferContext) {
    private val fit = ctx.fit

    /** The flat [wall] past an end, the [side] that rounds off into it, how far on it lies, and how deep past the side it begins and ends. */
    private class Nose(val wall: Face, val side: Face, val at: Vertex, val reach: Double, val depths: Pair<Double, Double>)

    private val noses: List<Nose> by lazy {
        val edge = ctx.edge
        val plain = edge.curve is Line || edge.curve is Circle
        if (ctx.convex || edge.isClosed || !plain) return@lazy emptyList()
        val found = listOf(edge.startVertex, edge.endVertex).mapNotNull(::noseAt)
        found.takeIf { all ->
            all.map { it.side }.distinct().size == 1 && all.maxOf { it.depths.first } < all.minOf { it.depths.second }
        }.orEmpty()
    }

    val walls: List<Face> get() = noses.map { it.wall }

    /** How far the bevel goes on past [end] to its nose; 0 where it has none. */
    fun reachAt(end: Vertex): Double = noses.firstOrNull { it.at === end }?.reach ?: 0.0

    val reach: Double get() = noses.maxOfOrNull { it.reach } ?: 0.0

    private fun noseAt(end: Vertex): Nose? {
        val next = ctx.nextFrom(end) ?: return null
        val far = next.otherVertex(end) ?: return null
        val round = ctx.body.facesOn(next).singleOrNull { it !== ctx.first && it !== ctx.second } ?: return null
        val side = listOf(ctx.first, ctx.second).singleOrNull { it !in ctx.body.facesOn(next) } ?: return null
        val rim = round.edges.filter { it !== next && (it.startVertex === far || it.endVertex === far) }
        val out = -ctx.edge.awayFrom(end)
        return rim.flatMap { along -> ctx.body.facesOn(along).filter { it !== round && it.surface is Plane }.map { along to it } }
            .firstNotNullOfOrNull { (along, wall) -> noseOf(end, side, along, wall, out) }
    }

    private fun noseOf(end: Vertex, side: Face, along: Edge, wall: Face, out: Vec3): Nose? {
        val normal = wall.normalAt(end.position)
        val facing = normal dot out
        val behind = -(wall.surface.signedDistance(end.position) * (if (wall.forward) 1.0 else -1.0))
        val into = -side.normalAt(end.position)
        val depth = { edges: List<Edge> -> edges.flatMap(Edge::sampled).maxOf { (it - end.position) dot into } }
        val (begins, ends) = depth(listOf(along)) to depth(wall.edges)
        if (facing <= fit.angular || minOf(behind, begins, ends - begins) <= fit.linear) return null
        val straight = ctx.size + (behind + (ctx.size + begins) * sqrt(1.0 - facing * facing)) / facing
        val reach = minOf(straight, furthestOut(end, normal, out))
        return Nose(wall, side, end, reach, begins to ends)
    }

    /** How far on past [end] a round edge comes furthest out along [normal]: past there it turns back behind a nose that lies so. */
    private fun furthestOut(end: Vertex, normal: Vec3, out: Vec3): Double {
        val circle = ctx.edge.curve as? Circle ?: return Double.POSITIVE_INFINITY
        val radial = (end.position - circle.frame.origin).normalized()
        return circle.radius * atan2(normal dot out, normal dot radial)
    }

    /**
     * The wedge's section [corners], its bevel's two ends and then its back, with the bevel run on past the side that rounds
     * off as deep as the round goes, and the back as deep. [flat] is a way in the section's plane.
     */
    fun deepened(corners: List<Vec2>, flat: (Vec3) -> Vec2): List<Vec2> {
        val side = noses.firstOrNull()?.side ?: return corners
        val into = flat(-side.normalAt(ctx.edge.midpoint)).let { it * (1.0 / it.length) }
        val depth = (noses.maxOf { it.depths.first } + noses.minOf { it.depths.second }) / 2.0
        val (near, other) = if ((corners[0] dot into) > (corners[1] dot into)) corners[0] to corners[1] else corners[1] to corners[0]
        val bevel = near - other
        val deep = near + bevel * (depth / (bevel dot into))
        return corners.map {
            if (it === near) {
                deep
            } else if (it === other) {
                it
            } else {
                it + into * depth
            }
        }
    }
}
