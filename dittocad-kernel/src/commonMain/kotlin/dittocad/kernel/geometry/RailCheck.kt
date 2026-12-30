package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

// A straight path in surface parameters witnesses both fits, split at every knot it crosses.
internal class RailCheck(private val landing: OffsetSurface, private val fit: Double) {
    private val base = landing.base
    private val u = uniqueKnotsIn(base.knotsU, base.spanU)
    private val v = uniqueKnotsIn(base.knotsV, base.spanV)
    private val charts = base.spans.associate { (it.span.fromU to it.span.fromV) to Chart(it) }
    private val frameBuf = DoubleArray(Framed.SIZE)

    private fun uniqueKnotsIn(knots: List<Double>, span: ClosedFloatingPointRange<Double>): List<Double> {
        val out = mutableListOf<Double>()
        var prev = Double.NaN
        for (i in knots.indices) {
            val k = knots[i]
            if (k in span && k != prev) {
                out.add(k)
                prev = k
            }
        }
        return out
    }

    private fun List<Double>.spanAt(x: Double): Double {
        val i = binarySearch(x)
        return this[(if (i >= 0) i else -i - 2).coerceIn(0, lastIndex - 1)]
    }

    private fun List<Double>.cuts(a: Double, b: Double): List<Double> {
        if (a == b) return emptyList()
        val low = minOf(a, b)
        val high = maxOf(a, b)
        val at = binarySearch(low)
        val first = if (at >= 0) at + 1 else -at - 1
        if (first >= size || this[first] >= high) return emptyList()
        return subList(first, size).asSequence().takeWhile { it < high }.map { (it - a) / (b - a) }.toList()
    }

    private fun framedGap(uv: Vec2, low: Vec3, high: Vec3): Gap {
        base.framed(uv.x, uv.y, frameBuf, keep = false, secondOrder = false)
        val px = frameBuf[Framed.POINT]
        val py = frameBuf[Framed.POINT + 1]
        val pz = frameBuf[Framed.POINT + 2]
        val ux = frameBuf[Framed.ALONG_U]
        val uy = frameBuf[Framed.ALONG_U + 1]
        val uz = frameBuf[Framed.ALONG_U + 2]
        val vx = frameBuf[Framed.ALONG_V]
        val vy = frameBuf[Framed.ALONG_V + 1]
        val vz = frameBuf[Framed.ALONG_V + 2]
        val nx = uy * vz - uz * vy
        val ny = uz * vx - ux * vz
        val nz = ux * vy - uy * vx
        val cross = sqrt(nx * nx + ny * ny + nz * nz)
        val scale = landing.distance / cross
        val dlx = low.x - px
        val dly = low.y - py
        val dlz = low.z - pz
        val dhx = high.x - (px + nx * scale)
        val dhy = high.y - (py + ny * scale)
        val dhz = high.z - (pz + nz * scale)
        return Gap(sqrt(dlx * dlx + dly * dly + dlz * dlz), sqrt(dhx * dhx + dhy * dhy + dhz * dhz), cross)
    }

    private fun interiorToSpan(uv: Vec2, span: ParameterSpan): Boolean =
        uv.x >= span.fromU && (uv.x < span.toU || span.toU == base.spanU.endInclusive) &&
            uv.y >= span.fromV && (uv.y < span.toV || span.toV == base.spanV.endInclusive)

    fun fits(curve: Curve, sheet: BSplineSurface): Boolean {
        if (sheet.weights != null || sheet.degreeV != 1) return false
        val bottom = BSplineCurve(sheet.degreeU, sheet.knotsU, sheet.net.map { it.first() })
        val top = BSplineCurve(sheet.degreeU, sheet.knotsU, sheet.net.map { it.last() })
        val cuts = sheet.knotsU.distinct()
        if (sheet.net.size != (cuts.size - 1) * sheet.degreeU + 1) return false
        return cuts.zipWithNext().withIndex().all { (i, interval) ->
            val (a, b) = interval
            val rail = sheet.net.subList(i * sheet.degreeU, (i + 1) * sheet.degreeU + 1)
            val bounds = Acceleration(
                acceleration(curve, a, b),
                acceleration(rail.map { it.first() }),
                acceleration(rail.map { it.last() }),
            )
            val span = Span(curve, bottom, top, bounds, b - a)
            val start = span.at(a, null)
            span.verifies(start, span.at(b, start.uv))
        }
    }

    private class Acceleration(val edge: Double, val low: Double, val high: Double)
    private class End(val t: Double, val uv: Vec2, val gap: Double, val baseGap: Gap)

    private inner class Span(val curve: Curve, val low: BSplineCurve, val high: BSplineCurve, val bound: Acceleration, val length: Double) {
        fun at(t: Double, hint: Vec2?): End {
            val p = curve.point(t)
            stillWanted()
            val raw = hint?.let { base.parametersWithin(p, fit, it) } ?: base.parameters(p)
            val uv = Vec2(raw.x.coerceIn(base.spanU), raw.y.coerceIn(base.spanV))
            val bottom = low.point(t)
            val top = high.point(t)
            val baseGap = framedGap(uv, bottom, top)
            val gap = maxOf(p.distanceTo(bottom), baseGap.low, baseGap.high)
            return End(t, uv, gap, baseGap)
        }

        fun verifies(a: End, b: End): Boolean {
            val fraction = (b.t - a.t) / length
            val error = maxOf(a.gap, b.gap)
            val t = (a.t + b.t) / 2
            return when {
                error > fit || !bound.edge.isFinite() -> false
                within(error, (bound.edge + bound.low) * fraction * fraction) && witnessed(a, b) -> true
                t <= a.t || t >= b.t || low.point(a.t) == low.point(b.t) -> false
                else -> at(t, (a.uv + b.uv) * (1.0 / 2)).let { mid -> verifies(a, mid) && verifies(mid, b) }
            }
        }

        private fun witnessed(a: End, b: End): Boolean {
            val knots = u.cuts(a.uv.x, b.uv.x) + v.cuts(a.uv.y, b.uv.y)
            if (knots.isEmpty()) return witnessedWhole(a, b)
            val cuts = listOf(0.0) + knots.sorted().distinct() + 1.0
            return cuts.zipWithNext().all { (start, end) -> witnessedPiece(a, b, start, end) }
        }

        private fun witnessedWhole(a: End, b: End): Boolean {
            val mid = (a.uv + b.uv) * (1.0 / 2)
            val chart = charts[u.spanAt(mid.x) to v.spanAt(mid.y)] ?: return false
            val first = if (interiorToSpan(a.uv, chart.span)) a.baseGap else chart.end(a.uv, low.point(a.t), high.point(a.t))
            val last = if (interiorToSpan(b.uv, chart.span)) b.baseGap else chart.end(b.uv, low.point(b.t), high.point(b.t))
            val fraction = (b.t - a.t) / length
            return chart.witnesses(a.uv, b.uv, first to last, fraction * fraction, bound)
        }

        private fun witnessedPiece(a: End, b: End, start: Double, end: Double): Boolean {
            val from = a.uv + (b.uv - a.uv) * start
            val to = a.uv + (b.uv - a.uv) * end
            val mid = (from + to) * (1.0 / 2)
            val chart = charts[u.spanAt(mid.x) to v.spanAt(mid.y)] ?: return false
            val x = a.t + start * (b.t - a.t)
            val y = a.t + end * (b.t - a.t)
            val first = chart.end(from, low.point(x), high.point(x))
            val last = chart.end(to, low.point(y), high.point(y))
            val fraction = (y - x) / length
            return chart.witnesses(from, to, first to last, fraction * fraction, bound)
        }
    }

    // Subtract the interpolating line. The error under a second derivative bound M is at most M t(1-t)/2.
    private fun within(end: Double, change: Double): Boolean {
        val maximum = change * 0.5 * (1.0 - 0.5) / 2
        return end + maximum <= fit
    }

    private class Gap(val low: Double, val high: Double, val cross: Double)

    private inner class Chart(private val patch: SpanPatch) {
        val span: ParameterSpan get() = patch.span
        private val derivatives by lazy { patch.bounds(highest = 3) }
        private var halvesU: Pair<Chart, Chart>? = null
        private var halvesV: Pair<Chart, Chart>? = null

        fun end(uv: Vec2, low: Vec3, high: Vec3): Gap {
            if (interiorToSpan(uv, patch.span)) return framedGap(uv, low, high)
            val values = patch.derivatives(uv.x, uv.y)
            val point = values[0][0]
            val normal = values[1][0] cross values[0][1]
            val top = point + normal * (landing.distance / normal.length)
            return Gap(low.distanceTo(point), high.distanceTo(top), normal.length)
        }

        fun witnesses(from: Vec2, to: Vec2, gaps: Pair<Gap, Gap>, scale: Double, bound: Acceleration): Boolean {
            var cur = this
            val along = to - from
            val (first, last) = gaps
            val cross = minOf(first.cross, last.cross)
            val lowErr = maxOf(first.low, last.low)
            val highErr = maxOf(first.high, last.high)
            var prevFirst = Double.POSITIVE_INFINITY
            var prevSecond = Double.POSITIVE_INFINITY
            while (true) {
                val surface = cur.acceleration(along, cross)
                if (within(lowErr, bound.low * scale + surface.first) &&
                    within(highErr, bound.high * scale + surface.second)
                ) {
                    return true
                }
                if (surface.first > prevFirst / 2 && surface.second > prevSecond / 2) return false
                prevFirst = surface.first
                prevSecond = surface.second
                cur = cur.childFor(from, to) ?: return false
            }
        }

        private fun childFor(from: Vec2, to: Vec2): Chart? {
            val s = patch.span
            val du = s.toU - s.fromU
            val dv = s.toV - s.fromV
            val reach = maxOf(abs(to.x - from.x), abs(to.y - from.y))
            val sideU = if (du > reach) halfSide(from.x, to.x, s.fromU, s.middleU, s.toU) else 0
            val sideV = if (dv > reach) halfSide(from.y, to.y, s.fromV, s.middleV, s.toV) else 0
            return when {
                sideU != 0 && (sideV == 0 || du >= dv) -> split(alongU = true, sideU < 0)
                sideV != 0 -> split(alongU = false, sideV < 0)
                else -> null
            }
        }

        private fun split(alongU: Boolean, firstHalf: Boolean): Chart {
            val pair = if (alongU) {
                halvesU ?: patch.halved(true).let { (a, b) -> Chart(a) to Chart(b) }.also { halvesU = it }
            } else {
                halvesV ?: patch.halved(false).let { (a, b) -> Chart(a) to Chart(b) }.also { halvesV = it }
            }
            return if (firstHalf) pair.first else pair.second
        }

        fun acceleration(along: Vec2, cross: Double): Pair<Double, Double> {
            val a = abs(along.x)
            val b = abs(along.y)
            fun d(i: Int, j: Int) = derivatives.of(i, j)
            fun first(i: Int, j: Int) = a * d(i + 1, j) + b * d(i, j + 1)
            fun second(i: Int, j: Int) = a * first(i + 1, j) + b * first(i, j + 1)
            val turning = first(1, 0) * d(0, 1) + d(1, 0) * first(0, 1)
            val least = cross - turning / 2
            val bend = second(0, 0)
            if (least <= 0.0) return bend to Double.POSITIVE_INFINITY
            val change = second(1, 0) * d(0, 1) + 2 * first(1, 0) * first(0, 1) + d(1, 0) * second(0, 1)
            // N=A/|A| gives |N''| <= |A''|/|A| + 3 |A'|^2/|A|^2.
            val normal = change / least + 3 * (turning / least) * (turning / least)
            return bend to bend + abs(landing.distance) * normal
        }
    }
}

private fun acceleration(points: List<Vec3>): Double {
    val n = points.lastIndex
    if (n < 2) return 0.0
    val scale = n.toDouble() * (n - 1).toDouble()
    var most = 0.0
    for (i in 0 until n - 1) {
        val a = points[i]
        val b = points[i + 1]
        val c = points[i + 2]
        val dx = c.x - 2.0 * b.x + a.x
        val dy = c.y - 2.0 * b.y + a.y
        val dz = c.z - 2.0 * b.z + a.z
        val len = sqrt(dx * dx + dy * dy + dz * dz) * scale
        if (len > most) most = len
    }
    return most
}

private fun acceleration(curve: Curve, a: Double, b: Double): Double = when (curve) {
    is Circle -> curve.radius * (b - a) * (b - a)
    is BSplineCurve -> acceleration(a, b, curve)
    else -> Double.POSITIVE_INFINITY
}

// Only the degree + 1 active points enter the weighted numerator and denominator on this knot span.
private fun acceleration(a: Double, b: Double, curve: BSplineCurve): Double {
    val knots = curve.knots
    val p = curve.degree
    val at = knots.binarySearch((a + b) / 2)
    val k = if (at >= 0) at else -at - 2
    if (k !in p until curve.points.size || a < knots[k] || b > knots[k + 1]) return Double.POSITIVE_INFINITY
    val active = k - p..k
    val origin = curve.points[k]
    val w = active.map { curve.weights?.get(it) ?: 1.0 }
    val delta = active.map { curve.points[it] - origin }
    val g = delta.zip(w) { d, weight -> d * weight }
    fun scale(i: Int, order: Int): Double {
        val index = i + k - p
        val width = knots[index + p + 1] - knots[index + order]
        return (b - a) * (p - order + 1) / width
    }
    val dg = (0 until p).map { (g[it + 1] - g[it]) * scale(it, 1) }
    val dw = (0 until p).map { (w[it + 1] - w[it]) * scale(it, 1) }
    val reach = delta.maxOf { it.length }
    val rate = dw.maxOf { abs(it) }
    val speed = (dg.maxOf { it.length } + reach * rate) / w.min()
    val second = (0 until p - 1).maxOfOrNull { (dg[it + 1] - dg[it]).length * scale(it, 2) } ?: 0.0
    val weight = (0 until p - 1).maxOfOrNull { abs(dw[it + 1] - dw[it]) * scale(it, 2) } ?: 0.0
    return (second + 2 * speed * rate + reach * weight) / w.min()
}

private fun halfSide(a: Double, b: Double, lo: Double, mid: Double, hi: Double): Int = when {
    mid <= lo || mid >= hi -> 0
    a <= mid && b <= mid -> -1
    a >= mid && b >= mid -> 1
    else -> 0
}
