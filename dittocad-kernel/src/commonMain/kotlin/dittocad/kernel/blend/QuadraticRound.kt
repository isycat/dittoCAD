package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal class QuadraticRound(
    private val up: Vec3,
    private val radius: Double,
    private val height: Double,
    private val orientation: Double,
    private val tolerance: Tolerance,
) {
    private val reach = sqrt(height * (2 * radius - height))

    private fun choose(n: Int, k: Int): Double {
        var result = 1.0
        for (i in 1..k) result = result * (n + 1 - i) / i
        return result
    }

    private fun product(a: DoubleArray, b: DoubleArray): DoubleArray {
        val n = a.lastIndex
        val m = b.lastIndex
        val out = DoubleArray(n + m + 1)
        for (k in 0..n + m) {
            var sum = 0.0
            for (i in maxOf(0, k - m)..minOf(k, n)) {
                sum += a[i] * b[k - i] * choose(n, i) * choose(m, k - i) / choose(n + m, k)
            }
            out[k] = sum
        }
        return out
    }

    private class Row(val point: Vec3, val normal: Vec3, val weight: Double)

    // A parallel at distance x advances by 1 - x times signed curvature per unit of arc length.
    private fun focal(p: List<Vec3>): Double {
        val a = p[1] - p.first()
        val b = p.last() - p[1]
        val diff = b - a
        val t = if (diff.length == 0.0) 0.0 else (-(a dot diff) / (diff dot diff)).coerceIn(0.0, 1.0)
        val speed = (a + diff * t).length
        val bend = ((up cross a) dot b) * orientation
        return if (bend <= 0.0) Double.POSITIVE_INFINITY else 2.0 * speed * speed * speed / bend
    }

    private fun pieces(curve: BSplineCurve): List<List<Vec3>> =
        (curve.degree..curve.points.lastIndex).filter { curve.knots[it + 1] > curve.knots[it] }.map { span(curve, it) }

    fun limit(curve: BSplineCurve): Double = pieces(curve).minOf(::focal)

    private fun rows(p: List<Vec3>, chord: Vec3): List<Row>? {
        val a = p[1] - p.first()
        val b = p.last() - p[1]
        if (minOf(a dot chord, b dot chord) <= tolerance.linear) return null
        val left = a.normalized()
        val right = b.normalized()
        val w = sqrt((1.0 + (left dot right)) / 2.0)
        if (w <= 0.0 || !w.isFinite()) return null
        // The circular arc of unit tangents has coordinates u, v in the two end tangents, divided by weight.
        val u = doubleArrayOf(1.0, 0.5 / w, 0.0)
        val v = doubleArrayOf(0.0, 0.5 / w, 1.0)
        val weight = doubleArrayOf(1.0, w, 1.0)
        val bl = b.length
        val al = a.length
        val first = doubleArrayOf(u[0] * bl, u[1] * bl, 0.0)
        val last = doubleArrayOf(0.0, v[1] * al, v[2] * al)
        val sum = doubleArrayOf(first[0], first[1] + last[1], last[2])
        val square = product(sum, sum)
        val denominator = product(weight, square)
        val x = product(weight, product(first, first))
        val y = product(weight, product(first, last))
        val z = product(weight, product(last, last))
        val m = product(u, square)
        val n = product(v, square)
        return List(denominator.size) { i ->
            val d = denominator[i]
            val at = (p.first() * x[i] + p[1] * (2 * y[i]) + p.last() * z[i]) / d
            val normal = (up cross (left * m[i] + right * n[i])) * (orientation / d)
            Row(at, normal, d)
        }
    }

    // In one quadratic span the middle control stays put. Each end lies on the leg next to it.
    private fun span(curve: BSplineCurve, i: Int): List<Vec3> {
        val knots = curve.knots
        val points = curve.points
        val a = (knots[i] - knots[i - 1]) / (knots[i + 1] - knots[i - 1])
        val b = (knots[i + 1] - knots[i]) / (knots[i + 2] - knots[i])
        val middle = points[i - 1]
        val start = points[i - 2] * (1.0 - a) + middle * a
        val finish = middle * (1.0 - b) + points[i] * b
        return listOf(start, middle, finish)
    }

    private fun joined(parts: List<List<Row>>): List<Row>? = buildList<Row> {
        for (next in parts) {
            if (isEmpty()) {
                addAll(next)
            } else {
                if (last().point.distanceTo(next.first().point) > tolerance.linear) return null
                if (last().normal.distanceTo(next.first().normal) > tolerance.angular) return null
                val factor = last().weight / next.first().weight
                next.drop(1).mapTo(this) { Row(it.point, it.normal, it.weight * factor) }
            }
        }
    }

    private fun clamped(curve: BSplineCurve): Boolean =
        curve.degree == 2 && curve.weights == null && curve.knots.first() == curve.from && curve.knots.last() == curve.to

    private fun controls(curve: BSplineCurve, width: Double): List<List<Row>>? {
        if (!clamped(curve)) return null
        val chord = (curve.points.last() - curve.points.first()).normalized()
        val pieces = pieces(curve)
        if (pieces.any { width >= focal(it) }) return null
        return pieces.map { rows(it, chord) ?: return null }
    }

    fun surface(curve: BSplineCurve, width: Double = reach): BSplineSurface? {
        val parts = controls(curve, width) ?: return null
        val rows = joined(parts) ?: return null
        val degree = parts.first().lastIndex
        val u = listOf(0.0) + (0..parts.size).flatMap { i -> List(degree) { i.toDouble() } } + parts.size.toDouble()
        val v = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val start = asin((reach - width) / radius)
        val end = asin(reach / radius)
        val half = (start + end) / 2.0
        val w = cos((end - start) / 2.0)
        val middle = if (width == reach) reach - radius * height / reach else reach - radius * sin(half) / w
        val rise = radius * (1.0 - cos(start))
        val lift = if (width == reach) 0.0 else radius * (1.0 - cos(half) / w)
        val net = rows.map { row ->
            val p = row.point
            listOf(p + row.normal * width + up * rise, p + row.normal * middle + up * lift, p + up * height)
        }
        val weights = rows.map { listOf(it.weight, it.weight * w, it.weight) }
        return BSplineSurface(degree, 2, u, v, net, weights)
    }
}
