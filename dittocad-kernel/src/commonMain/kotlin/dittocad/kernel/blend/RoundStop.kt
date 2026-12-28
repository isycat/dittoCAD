package dittocad.kernel.blend

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.throughRound
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

internal object RoundStopWork {
    var sections = 0L
    var boundaries = 0L
}

// A section wholly inside a convex wall ends the tool before it can cut through the far side.
internal class RoundStop(val wall: Face, val reach: Double) {
    companion object {
        fun of(body: Body, ball: RollingBall, end: Vertex, fit: Tolerance): RoundStop? {
            val wall = body.facesAt[end]?.singleOrNull { it !== ball.first && it !== ball.second } ?: return null
            if (wall.forward != ball.convex || !WholeRound.stands(wall.surface)) return null
            val sides = listOf(ball.first, ball.second)
            if (sides.any { it.surface !is Plane }) return null
            val other = if (end === ball.edge.startVertex) ball.edge.endVertex else ball.edge.startVertex
            val along = (ball.path as? Line)?.direction ?: return null
            val way = if ((end.position - other.position) dot along > 0.0) along else -along
            val section = EndSection(wall.surface, way, fit)
            val rails = sides.map { face ->
                val contact = ball.contactOn(face)
                contact.point(contact.parameter(end.position))
            }
            return section.stop(end, wall, rails)
        }
    }
}

private class EndSection(private val surface: Surface, private val way: Vec3, private val fit: Tolerance) {
    private class Span(val point: Vec3, val enter: Double, val exit: Double)

    private fun span(point: Vec3): Span? {
        RoundStopWork.sections++
        val roots = throughRound(Line(point, way), surface, fit)
        return if (roots.size == 2) Span(point, roots.first(), roots.last()) else null
    }

    fun stop(end: Vertex, wall: Face, rails: List<Vec3>): RoundStop? {
        val corner = span(end.position) ?: return null
        val spans = rails.mapNotNull(::span)
        if (spans.size != rails.size || abs(corner.enter) > fit.linear) return null
        val all = spans + corner
        val from = all.maxOf { it.enter }.coerceAtLeast(0.0)
        val to = all.minOf { it.exit }
        val reach = (from + to) / 2.0
        return RoundStop(wall, reach).takeIf {
            from < to && all.all { surface.signedDistance(it.point + way * reach) < -fit.linear } &&
                covered(end, wall, all)
        }
    }

    private fun covered(end: Vertex, wall: Face, spans: List<Span>): Boolean {
        val box = patch(spans, end.position) ?: return false
        val near = wall.edgeTree.overlapping(box, fit.linear)
        RoundStopWork.boundaries += near.size
        val contacts = spans.dropLast(1).map { it.point + way * it.enter }
        if (near.size != contacts.size) return false
        val borders = near.map { wall.edges[it] }
        if (borders.any { it.startVertex !== end && it.endVertex !== end }) return false
        val on = contacts.map { p -> borders.singleOrNull { it.distanceTo(p) <= fit.linear } }
        return null !in on && on.toSet().size == contacts.size
    }

    // The entry distance is convex over the section, above its tangent at the sharp edge.
    private fun patch(spans: List<Span>, origin: Vec3): Aabb? {
        val normal = surface.normal(surface.parameters(origin))
        val rate = normal dot way
        if (rate >= -fit.angular) return null
        val tangent = surface.point(surface.parameters(origin))
        val low = spans.minOf { ((tangent - it.point) dot normal) / rate }
        val high = spans.maxOf { it.enter }
        return Aabb.of(spans.flatMap { listOf(it.point + way * low, it.point + way * high) })
    }
}
