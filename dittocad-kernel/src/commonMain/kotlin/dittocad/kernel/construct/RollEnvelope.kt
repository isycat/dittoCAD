package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.SpanPatch
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.spanPatches
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.max

// A point within r of an axial graph has a foot within r of its own axial station.
internal class RollGraph(
    private val origin: Vec3,
    private val axis: Vec3,
    val position: (Double) -> Vec3,
    val tangent: (Double) -> Vec3,
    val acceleration: (Double, Double) -> Double?,
    val stationRate: ((List<Vec3>) -> Double)? = null,
) {
    fun level(p: Vec3) = (p - origin) dot axis
}

internal class RollEnvelope(
    private val source: BSplineSurface,
    private val radius: Double,
    private val within: Double,
    private val graph: RollGraph,
) {
    private val precision = Tolerance.DEFAULT.linear
    private val outer = radius + within

    fun holds() = radius > within && source.spanPatches().all(::holdsOver)

    private fun holdsOver(patch: SpanPatch): Boolean {
        val net = patch.weighted
        val stride = net.size / ((patch.degreeU + 1) * (patch.degreeV + 1))
        val points = (net.indices step stride).map { k -> Vec3(net[k], net[k + 1], net[k + 2]) / net[k + stride - 1] }
        val low = points.minOf(graph::level) - outer
        val high = points.maxOf(graph::level) + outer
        val bend = graph.acceleration(low, high) ?: return false
        val middle = patch.point(patch.span.middleU, patch.span.middleV)
        val t = foot(middle, low, high)
        val at = graph.position(t)
        val tangentAt = graph.tangent(t)
        val speed2 = tangentAt dot tangentAt
        val inSpan = points.all { t + (((it - at) dot tangentAt) / speed2) in low..high }
        val range = if (inSpan) deviations(t, points, middle, bend, max(high - t, t - low)) else null
        return when {
            range != null && range.first >= radius - within + precision && range.second <= outer - precision -> true
            range != null && (range.first > outer || range.second < radius - within) -> false
            else -> {
                val (u, v) = patch.netLengths()
                if (max(u, v) <= precision) return false
                val (left, right) = patch.halved(u > v)
                holdsOver(left) && holdsOver(right)
            }
        }
    }

    private fun foot(p: Vec3, low: Double, high: Double): Double {
        var a = low
        var b = high
        while (b - a > precision) {
            val t = (a + b) / 2
            if (t <= a || t >= b) break
            if (((graph.position(t) - p) dot graph.tangent(t)) < 0.0) a = t else b = t
        }
        return (a + b) / 2
    }

    private fun deviations(t: Double, points: List<Vec3>, sample: Vec3, bend: Double, reach: Double): Pair<Double, Double>? {
        val c = graph.position(t)
        val d = graph.tangent(t)
        val speed = d.length
        // The foot equation bounds travel along the tangent, less the quadratic remainder on the reachable arc.
        val speed2 = speed * speed
        val rate = graph.stationRate?.invoke(points)?.coerceAtMost(speed2) ?: (speed2 - bend * (outer + speed * reach / 2))
        val direction = d / speed
        fun across(p: Vec3): Vec3 = (p - c).let { it - direction * (it dot direction) }
        val radial = across(sample)
        if (rate <= 0.0 || radial.length <= precision) return null
        val normal = radial.normalized()
        val travel = points.maxOf { abs((it - c) dot d) } / rate
        if (travel > reach) return null
        val error = bend * travel * travel / 2
        val lower = points.minOf { (it - c) dot normal } - error
        val upper = points.maxOf { across(it).length } + error
        return lower to upper
    }
}
