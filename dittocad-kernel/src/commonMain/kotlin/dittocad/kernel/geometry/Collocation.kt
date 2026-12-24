package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.pow

/** A cubic's degree: it takes a point and a slope at each of its two ends. */
internal val CUBIC_DEGREE = listOf(Curve::point, Curve::derivative).size * 2 - 1

/** Where a B-spline of [degree] over [knots] is laid through points, one for each of its control points: the means of [degree] knots in turn. */
internal fun grevilleAbscissae(knots: List<Double>, degree: Int): DoubleArray {
    val n = knots.size - degree - 1
    val lo = knots[degree]
    val hi = knots[n]
    return DoubleArray(n) { i ->
        var sum = 0.0
        for (k in 1..degree) sum += knots[i + k]
        (sum / degree).coerceIn(lo, hi)
    }
}

/** How much each of the [n] control points of a B-spline of [degree] over [knots] counts at [t]. */
internal fun bsplineBasisRow(knots: List<Double>, degree: Int, n: Int, t: Double): DoubleArray {
    val row = DoubleArray(n)
    val lo = knots[degree]
    val hi = knots[n]
    return when {
        t <= lo -> row.also { it[0] = 1.0 }
        t >= hi -> row.also { it[n - 1] = 1.0 }
        else -> fillBasisRow(knots, degree, n, t, row)
    }
}

/** The rows that [mat] takes to [rhs], by elimination with partial pivoting; null where it is singular. Neither is changed. */
internal fun solveCollocation(mat: Array<DoubleArray>, rhs: Array<DoubleArray>): Array<DoubleArray>? {
    val n = mat.size
    val cols = rhs[0].size
    val a = Array(n) { i -> mat[i].copyOf() }
    val b = Array(n) { i -> rhs[i].copyOf() }
    val pivotFloor = 1e-14
    for (k in 0 until n) {
        val piv = (k until n).maxBy { abs(a[it][k]) }
        if (abs(a[piv][k]) <= pivotFloor) return null
        if (piv != k) {
            val tmpA = a[k]
            a[k] = a[piv]
            a[piv] = tmpA
            val tmpB = b[k]
            b[k] = b[piv]
            b[piv] = tmpB
        }
        val akk = a[k][k]
        for (i in k + 1 until n) {
            eliminatePivotRow(a, b, k, i, akk)
        }
    }
    return backSubstitute(a, b, cols)
}

private fun fillBasisRow(knots: List<Double>, degree: Int, n: Int, t: Double, row: DoubleArray): DoubleArray {
    var span = degree
    while (span < n - 1 && t >= knots[span + 1]) span++
    val b = DoubleArray(degree + 1)
    b[0] = 1.0
    for (k in 1..degree) {
        val next = DoubleArray(degree + 1)
        for (r in 0 until k) {
            val left = knots[span + 1 - k + r]
            val right = knots[span + 1 + r]
            val denom = right - left
            if (denom > 0.0) {
                val w = b[r] / denom
                next[r] += w * (right - t)
                next[r + 1] += w * (t - left)
            }
        }
        for (r in 0..k) b[r] = next[r]
    }
    for (r in 0..degree) {
        val idx = span - degree + r
        if (idx in 0 until n) row[idx] = b[r]
    }
    return row
}

private fun eliminatePivotRow(a: Array<DoubleArray>, b: Array<DoubleArray>, k: Int, i: Int, akk: Double) {
    val f = a[i][k] / akk
    if (f == 0.0) return
    for (j in k + 1 until a.size) a[i][j] -= f * a[k][j]
    for (c in b[i].indices) b[i][c] -= f * b[k][c]
}

private fun backSubstitute(a: Array<DoubleArray>, b: Array<DoubleArray>, cols: Int): Array<DoubleArray> {
    val n = a.size
    val x = Array(n) { DoubleArray(cols) }
    for (k in n - 1 downTo 0) {
        val akk = a[k][k]
        for (c in 0 until cols) {
            var s = b[k][c]
            for (j in k + 1 until n) s -= a[k][j] * x[j][c]
            x[k][c] = s / akk
        }
    }
    return x
}

/** The control points that take each column of [rows] at the parameters [at], one for each of them, by a cubic B-spline over [knots]. */
internal fun controlsThrough(knots: List<Double>, at: DoubleArray, rows: List<List<Vec3>>): List<List<Vec3>>? {
    val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
    val basis = Array(at.size) { bsplineBasisRow(knots, CUBIC_DEGREE, at.size, at[it]) }
    val right = Array(at.size) { i -> rows[i].flatMap { p -> axes.map { p dot it } }.toDoubleArray() }
    return solveCollocation(basis, right)?.map { row ->
        row.toList().chunked(axes.size) { on -> axes.zip(on) { axis, far -> axis * far }.reduce(Vec3::plus) }
    }
}

/**
 * Into how many pieces the net of a cubic B-spline [size] wide is parted in turn until it lies within [fit] of what it is
 * laid through: twice as many each time, and no more than a smooth shape asks, the error falling with the fourth power.
 */
internal fun netsUpTo(size: Double, fit: Double): Sequence<Int> =
    (2 * (size / fit).pow(1.0 / (CUBIC_DEGREE + 1))).let { finest -> generateSequence(1) { it * 2 }.takeWhile { it <= finest } }

/** The curve at [point], from [from] to [to], as a cubic B-spline through points of it within [fit]; null where it bends too much for one. */
internal fun cubicThrough(from: Double, to: Double, fit: Double, point: (Double) -> Vec3): BSplineCurve? =
    netsUpTo(point(from).distanceTo(point(to)), fit).firstNotNullOfOrNull { pieces ->
        val joints = (0..pieces).map { from + (to - from) * it / pieces }
        val knots = List(CUBIC_DEGREE) { from } + joints + List(CUBIC_DEGREE) { to }
        val at = grevilleAbscissae(knots, CUBIC_DEGREE)
        controlsThrough(knots, at, at.map { listOf(point(it)) })?.let { BSplineCurve(CUBIC_DEGREE, knots, it.flatten()) }
            ?.takeIf { made -> joints.zipWithNext().all { (a, b) -> ((a + b) / 2).let { made.point(it).distanceTo(point(it)) <= fit } } }
    }
