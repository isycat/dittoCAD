package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs

// A straight path in surface parameters witnesses both fits, split at every knot it crosses.
internal class RailCheck(private val landing: OffsetSurface, private val fit: Double) {
    private val base = landing.base
    private val u = base.knotsU.filter { it in base.spanU }.distinct()
    private val v = base.knotsV.filter { it in base.spanV }.distinct()
    private val charts = base.spans.associate { (it.span.fromU to it.span.fromV) to Chart(it) }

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
        return subList(first, size).asSequence().takeWhile { it < high }.map { (it - a) / (b - a) }.toList()
    }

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
            span.verifies(span.at(a), span.at(b))
        }
    }

    private class Acceleration(val edge: Double, val low: Double, val high: Double)
    private class End(val t: Double, val uv: Vec2, val gap: Double)

    private inner class Span(val curve: Curve, val low: BSplineCurve, val high: BSplineCurve, val bound: Acceleration, val length: Double) {
        fun at(t: Double): End {
            val p = curve.point(t)
            stillWanted()
            val raw = base.parameters(p)
            val uv = Vec2(raw.x.coerceIn(base.spanU), raw.y.coerceIn(base.spanV))
            val bottom = low.point(t)
            val gap = maxOf(p.distanceTo(bottom), base.point(uv).distanceTo(bottom), landing.point(uv).distanceTo(high.point(t)))
            return End(t, uv, gap)
        }

        fun verifies(a: End, b: End): Boolean {
            val fraction = (b.t - a.t) / length
            val error = maxOf(a.gap, b.gap)
            val t = (a.t + b.t) / 2
            return when {
                error > fit || !bound.edge.isFinite() -> false
                within(error, (bound.edge + bound.low) * fraction * fraction) && witnessed(a, b) -> true
                t <= a.t || t >= b.t || low.point(a.t) == low.point(b.t) -> false
                else -> at(t).let { mid -> verifies(a, mid) && verifies(mid, b) }
            }
        }

        private fun witnessed(a: End, b: End): Boolean {
            val knots = u.cuts(a.uv.x, b.uv.x) + v.cuts(a.uv.y, b.uv.y)
            val cuts = listOf(0.0) + knots.sorted().distinct() + 1.0
            return cuts.zipWithNext().all { (start, end) ->
                val from = a.uv + (b.uv - a.uv) * start
                val to = a.uv + (b.uv - a.uv) * end
                val mid = (from + to) * 0.5
                val chart = charts[u.spanAt(mid.x) to v.spanAt(mid.y)] ?: return false
                val x = a.t + start * (b.t - a.t)
                val y = a.t + end * (b.t - a.t)
                val first = chart.end(from, low.point(x), high.point(x))
                val last = chart.end(to, low.point(y), high.point(y))
                val fraction = (y - x) / length
                val surface = chart.acceleration(to - from, minOf(first.cross, last.cross))
                val scale = fraction * fraction
                within(maxOf(first.low, last.low), bound.low * scale + surface.first) &&
                    within(maxOf(first.high, last.high), bound.high * scale + surface.second)
            }
        }
    }

    // Subtract the interpolating line. The error under a second derivative bound M is at most M t(1-t)/2.
    private fun within(end: Double, change: Double): Boolean {
        val maximum = change * 0.5 * (1.0 - 0.5) / 2
        return end + maximum <= fit
    }

    private class Gap(val low: Double, val high: Double, val cross: Double)

    private inner class Chart(private val patch: SpanPatch) {
        private val derivatives by lazy { patch.bounds(highest = 3) }

        fun end(uv: Vec2, low: Vec3, high: Vec3): Gap {
            val values = patch.derivatives(uv.x, uv.y)
            val point = values[0][0]
            val normal = values[1][0] cross values[0][1]
            val top = point + normal * (landing.distance / normal.length)
            return Gap(low.distanceTo(point), high.distanceTo(top), normal.length)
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

private fun shifts(points: List<Vec3>) = points.zipWithNext { x, y -> (y - x) * points.lastIndex.toDouble() }

private fun acceleration(points: List<Vec3>) = shifts(shifts(points)).maxOfOrNull { it.length } ?: 0.0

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
