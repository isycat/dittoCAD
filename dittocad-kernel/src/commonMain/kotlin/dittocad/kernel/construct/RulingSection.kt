package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.binomials
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sign

internal class RulingSection private constructor(
    private val rows: List<BSplineCurve>,
    private val fit: Tolerance,
    private val departure: Double,
) {
    private val front get() = rows.first()
    val back get() = rows.last()

    companion object {
        fun from(patch: BSplineSurface, at: Vec3, along: Vec3, fit: Tolerance): RulingSection? =
            read(patch, at, along, fit) ?: read(patch.transposed(), at, along, fit)

        private fun clamped(patch: BSplineSurface): Boolean {
            val u = patch.knotsU
            val v = patch.knotsV
            val first = u[patch.degreeU] == u.first() && u[patch.net.size] == u.last()
            val second = v[patch.degreeV] == v.first() && v[patch.net.first().size] == v.last()
            return first && second
        }

        private fun read(patch: BSplineSurface, at: Vec3, along: Vec3, fit: Tolerance): RulingSection? {
            val rows = patch.net
            if (patch.weights != null || rows.size != patch.degreeU + 1 || !clamped(patch)) return null
            val near = listOf(rows.first(), rows.last()).singleOrNull { row ->
                minOf(row.first().distanceTo(at), row.last().distanceTo(at)) <= fit.linear
            } ?: return null
            val flip = near.last().distanceTo(at) <= fit.linear
            val end = if (flip) near.first() else near.last()
            val ordered = if (near === rows.first()) rows else rows.asReversed()
            return if (end.distanceTo(along) <= fit.linear) oriented(patch, ordered, flip, fit) else null
        }

        private fun oriented(patch: BSplineSurface, rows: List<List<Vec3>>, flip: Boolean, fit: Tolerance): RulingSection {
            val departure = rows.indices.maxOf { i ->
                val t = i.toDouble() / patch.degreeU
                rows[i].indices.maxOf { j ->
                    val p = rows.first()[j] * (1.0 - t) + rows.last()[j] * t
                    rows[i][j].distanceTo(p)
                }
            }
            val straight = departure <= fit.linear
            val controls = if (straight) listOf(rows.first(), rows.last()) else rows
            val knots = if (flip) patch.knotsV.asReversed().map { -it } else patch.knotsV
            val curves = controls.map { row -> BSplineCurve(patch.degreeV, knots, if (flip) row.asReversed() else row) }
            return RulingSection(curves, fit, if (straight) departure else 0.0)
        }
    }

    private class Weighted(val p: Vec3, val w: Double)

    private fun multiply(a: DoubleArray, b: DoubleArray): DoubleArray {
        val x = binomials(a.lastIndex)
        val y = binomials(b.lastIndex)
        val totals = binomials(a.lastIndex + b.lastIndex)
        return DoubleArray(totals.size) { k ->
            val start = maxOf(0, k - b.lastIndex)
            val end = minOf(k, a.lastIndex)
            var sum = 0.0
            for (i in start..end) sum += a[i] * b[k - i] * x[i] * y[k - i]
            sum / totals[k]
        }
    }

    private fun piece(net: List<List<Vec3>>, normal: Vec3, h: (Vec3) -> Double): List<Weighted>? {
        val heights = Array(net.size) { r -> DoubleArray(net[r].size) { c -> h(net[r][c]) } }
        val f = heights.first()
        val g = heights.last()
        val direction = sign(g.first() - f.first())
        if (f.indices.any { (g[it] - f[it]) * direction <= fit.linear }) return null
        for (r in 0 until heights.lastIndex) {
            val p = heights[r]
            val q = heights[r + 1]
            for (i in p.indices) {
                if ((q[i] - p[i]) * direction <= 0.0) return null
            }
        }
        val a = DoubleArray(g.size) { direction * g[it] }
        val b = DoubleArray(f.size) { -direction * f[it] }
        val order = net.lastIndex
        val binomial = binomials(order)
        // The chord-plane root gives a rational parameter. Compose the full surface there before projecting.
        val factors = Array(net.size) { r ->
            var product = doubleArrayOf(binomial[r])
            for (i in 0 until order) product = multiply(product, if (i < r) b else a)
            product
        }
        return Product(net, factors).projected(normal, h)
    }

    private inner class Product(val net: List<List<Vec3>>, val factors: Array<DoubleArray>) {
        private val x = binomials(front.degree)
        private val y = binomials(front.degree * net.lastIndex)
        private val totals = binomials(front.degree * net.size)

        private fun at(k: Int): Weighted? {
            var v = Vec3.ZERO
            var w = 0.0
            for (i in maxOf(0, k - y.lastIndex)..minOf(k, x.lastIndex)) {
                val j = k - i
                val share = x[i] * y[j] / totals[k]
                for (r in net.indices) {
                    val coefficient = share * factors[r][j]
                    v += net[r][i] * coefficient
                    w += coefficient
                }
            }
            return if (w.isFinite() && w > 0.0) Weighted(v / w, w) else null
        }

        fun projected(normal: Vec3, h: (Vec3) -> Double): List<Weighted>? {
            return totals.indices.map { k ->
                val control = at(k) ?: return null
                val gap = h(control.p)
                // Projection error is the rational average of these signed distances, with positive weights.
                if (!gap.isFinite() || abs(gap) + departure > fit.linear) return null
                Weighted(control.p - normal * gap, control.w)
            }
        }
    }

    private fun controls(curve: BSplineCurve, span: Int): List<Vec3> {
        val n = curve.degree
        val knots = curve.knots
        val start = span - n
        val values = Array(n + 1) { curve.points[start + it] }
        // The polar form at n-j left ends and j right ends gives Bezier point j without splitting the rest of the curve.
        return List(n + 1) { j ->
            if (j > 0) {
                for (i in 0..n) values[i] = curve.points[start + i]
            }
            for (r in 1..n) {
                val t = if (r <= n - j) knots[span] else knots[span + 1]
                for (i in n downTo r) {
                    val lower = knots[start + i]
                    val upper = knots[span + i + 1 - r]
                    val share = (t - lower) / (upper - lower)
                    values[i] = values[i - 1] * (1.0 - share) + values[i] * share
                }
            }
            values[n]
        }
    }

    fun section(a: Double, b: Double, normal: Vec3, h: (Vec3) -> Double): BSplineCurve? {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return RulingSection(rows.map { it.between(lo, hi) }, fit, departure).section(normal, h)
    }

    fun section(normal: Vec3, h: (Vec3) -> Double): BSplineCurve? {
        val degree = rows.size * front.degree
        val original = front.knots
        val spans = (front.degree until front.points.size).filter { original[it + 1] > original[it] }
        if (spans.isEmpty() || spans.zipWithNext().any { (a, b) -> b - a > front.degree }) return null
        val pieces = spans.map { i ->
            piece(rows.map { controls(it, i) }, normal, h) ?: return null
        }
        val controls = listOf(pieces.first().first()) + pieces.flatMap { it.drop(1) }
        val stops = spans.map { original[it] } + front.to
        val knots = listOf(front.from) + stops.flatMap { x -> List(degree) { x } } + front.to
        return BSplineCurve(degree, knots, controls.map { it.p }, controls.map { it.w })
    }

    fun held(a: Double, b: Double, h: (Vec3) -> Double): Boolean {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        val p = front.between(lo, hi).points.map(h)
        val q = back.between(lo, hi).points.map(h)
        val factor = sign(q.first() - p.first())
        return p.indices.all { p[it] * factor <= fit.linear && q[it] * factor >= -fit.linear }
    }

    fun crossing(rail: BSplineCurve, x: (Vec3) -> Double): Double? {
        val controls = rail.points.map(x)
        if (!controls.zipWithNext().all { (a, b) -> b > a }) return null
        if (controls.first() >= -fit.linear || controls.last() <= fit.linear) return null
        var low = rail.from
        var high = rail.to
        while (true) {
            val mid = (low + high) / 2.0
            if (mid == low || mid == high) return mid.takeIf { abs(x(rail.point(mid))) <= fit.linear }
            if (x(rail.point(mid)) > 0) high = mid else low = mid
        }
    }
}
