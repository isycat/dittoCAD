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

    private class Station(val at: Vec3, val tangent: Vec3, val bend: Double, val reach: Double)

    private class PatchPoints(val points: List<Vec3>, val low: Double, val high: Double)

    private fun readPatch(patch: SpanPatch): PatchPoints {
        val net = patch.weighted
        val count = (patch.degreeU + 1) * (patch.degreeV + 1)
        val stride = net.size / count
        val points = ArrayList<Vec3>(count)
        var minLevel = Double.POSITIVE_INFINITY
        var maxLevel = Double.NEGATIVE_INFINITY
        var k = 0
        while (k < net.size) {
            val invW = 1.0 / net[k + stride - 1]
            val p = Vec3(net[k] * invW, net[k + 1] * invW, net[k + 2] * invW)
            points.add(p)
            val lv = graph.level(p)
            if (lv < minLevel) minLevel = lv
            if (lv > maxLevel) maxLevel = lv
            k += stride
        }
        return PatchPoints(points, minLevel - outer, maxLevel + outer)
    }

    private fun holdsOver(patch: SpanPatch): Boolean {
        val read = readPatch(patch)
        val points = read.points
        val low = read.low
        val high = read.high
        val bend = graph.acceleration(low, high) ?: return false
        val middle = patch.point(patch.span.middleU, patch.span.middleV)
        val t = foot(middle, low, high)
        val at = graph.position(t)
        val tangentAt = graph.tangent(t)
        val speed2 = tangentAt dot tangentAt
        val inSpan = points.all { t + (((it - at) dot tangentAt) / speed2) in low..high }
        val range = if (inSpan) deviations(Station(at, tangentAt, bend, max(high - t, t - low)), points, middle) else null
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

    private fun deviations(station: Station, points: List<Vec3>, sample: Vec3): Pair<Double, Double>? {
        val c = station.at
        val d = station.tangent
        val speed = d.length
        // The foot equation bounds travel along the tangent, less the quadratic remainder on the reachable arc.
        val speed2 = speed * speed
        val rate = graph.stationRate?.invoke(points)?.coerceAtMost(speed2)
            ?: (speed2 - station.bend * (outer + speed * station.reach / 2))
        val direction = d / speed
        val sampleDelta = sample - c
        val radial = sampleDelta - direction * (sampleDelta dot direction)
        if (rate <= 0.0 || radial.length <= precision) return null
        val normal = radial.normalized()
        var maxDot = 0.0
        for (p in points) {
            val v = abs((p - c) dot d)
            if (v > maxDot) maxDot = v
        }
        val travel = maxDot / rate
        if (travel > station.reach) return null
        val error = station.bend * travel * travel / 2
        var minNorm = Double.POSITIVE_INFINITY
        var maxAcross = 0.0
        for (p in points) {
            val delta = p - c
            val alongNorm = delta dot normal
            if (alongNorm < minNorm) minNorm = alongNorm
            val acrossLen = (delta - direction * (delta dot direction)).length
            if (acrossLen > maxAcross) maxAcross = acrossLen
        }
        return (minNorm - error) to (maxAcross + error)
    }
}
