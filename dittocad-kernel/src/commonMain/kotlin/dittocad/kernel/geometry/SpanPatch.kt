package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.ulp

/*
 * A B-spline surface's knot spans, each as one rational Bézier patch (Piegl & Tiller, The NURBS Book, algorithm A5.6,
 * decomposing a spline into Bézier segments), and proven bounds on how far each reaches and how fast it turns: a
 * Bernstein sum lies within the hull of its coefficients. See docs/design/proven-span-bounds.md.
 */

/** A box of parameters, [fromU] to [toU] along u and [fromV] to [toV] along v. */
internal class ParameterSpan(val fromU: Double, val toU: Double, val fromV: Double, val toV: Double) {
    val middleU: Double get() = (fromU + toU) * HALF
    val middleV: Double get() = (fromV + toV) * HALF

    /** Its two halves across the middle along u ([alongU]) or v. */
    fun halves(alongU: Boolean): Pair<ParameterSpan, ParameterSpan> = if (alongU) {
        ParameterSpan(fromU, middleU, fromV, toV) to ParameterSpan(middleU, toU, fromV, toV)
    } else {
        ParameterSpan(fromU, toU, fromV, middleV) to ParameterSpan(fromU, toU, middleV, toV)
    }
}

/**
 * One knot span of a surface, [span], as a rational Bézier patch of degrees [degreeU] and [degreeV]: its control points
 * with their weights, x·w, y·w, z·w and w, row by row along u.
 */
internal class SpanPatch(val degreeU: Int, val degreeV: Int, val span: ParameterSpan, private val weighted: DoubleArray) {
    private val across = degreeV + 1

    private fun at(i: Int, j: Int, c: Int) = weighted[(i * across + j) * HOMOGENEOUS + c]

    /** The patch's point at [u], [v] within its span, by de Casteljau's steps: what the surface gives there. */
    fun point(u: Double, v: Double): Vec3 {
        val s = (u - span.fromU) / (span.toU - span.fromU)
        val t = (v - span.fromV) / (span.toV - span.fromV)
        val rows =
            Array(degreeU + 1) { i -> casteljau(DoubleArray(across * HOMOGENEOUS) { weighted[i * across * HOMOGENEOUS + it] }, degreeV, t) }
        val point = casteljau(DoubleArray((degreeU + 1) * HOMOGENEOUS) { rows[it / HOMOGENEOUS][it % HOMOGENEOUS] }, degreeU, s)
        return Vec3(point[0] / point[AXES], point[1] / point[AXES], point[2] / point[AXES])
    }

    /**
     * The patch in two halves at the middle of its span along u ([alongU]) or v, by de Casteljau's steps on its weighted
     * points: each half the very surface over its half of the span, its own points nearer it, its bounds the tighter.
     */
    fun halved(alongU: Boolean): Pair<SpanPatch, SpanPatch> {
        val (first, second) = DoubleArray(weighted.size) to DoubleArray(weighted.size)
        val degree = if (alongU) degreeU else degreeV
        val index = { line: Int, k: Int -> if (alongU) (k * across + line) * HOMOGENEOUS else (line * across + k) * HOMOGENEOUS }
        for (line in 0 until if (alongU) across else degreeU + 1) {
            val work = DoubleArray((degree + 1) * HOMOGENEOUS) { weighted[index(line, it / HOMOGENEOUS) + it % HOMOGENEOUS] }
            splitLine(work, degree, { r, from -> work.copyInto(first, index(line, r), from, from + HOMOGENEOUS) }) { r, from ->
                work.copyInto(second, index(line, r), from, from + HOMOGENEOUS)
            }
        }
        val (low, high) = span.halves(alongU)
        return SpanPatch(degreeU, degreeV, low, first) to SpanPatch(degreeU, degreeV, high, second)
    }

    /**
     * Proven bounds on the patch's derivatives over its span, of every order up to [highest] all told (a step's bend asks the second, how fast it changes the third): [Bounds.of]
     * (a, b) is at least |∂ᵃᵤ∂ᵇᵥ S| at every point of the span. The numerator and weight are bounded by their Bernstein
     * coefficients' differences, and the quotient's from S AXES = N by Leibniz' rule, each order from those before it. The
     * numerator is first moved by a point of the patch times the weight, so the zeroth order is how far the patch
     * reaches from that point.
     */
    fun bounds(highest: Int): Bounds {
        val middle = point(span.middleU, span.middleV)
        val (du, dv) = (span.toU - span.fromU) to (span.toV - span.fromV)
        val numerator = Array(highest + 1) { DoubleArray(highest + 1) }
        val weight = Array(highest + 1) { DoubleArray(highest + 1) }
        orders(highest).filter { (a, b) -> a <= degreeU && b <= degreeV }.forEach { (a, b) ->
            val scale = falling(degreeU, a) * falling(degreeV, b) / (pow(du, a) * pow(dv, b))
            val (n, w) = differenced(a, b, middle)
            numerator[a][b] = n * scale
            weight[a][b] = w * scale
        }
        val least = (0 until weighted.size / HOMOGENEOUS).minOf { weighted[it * HOMOGENEOUS + AXES] }
        check(least > 0.0) { "a span's weights are positive" }
        val quotient = Array(highest + 1) { DoubleArray(highest + 1) }
        // In order of the order all told, so that each is bounded from those of lower orders, found already.
        orders(highest).forEach { (a, b) ->
            val lower = orders(highest).filter { (c, d) -> c <= a && d <= b && (c != a || d != b) }
            val sum = numerator[a][b] + lower.sumOf { (c, d) -> choose(a, c) * choose(b, d) * quotient[c][d] * weight[a - c][b - d] }
            quotient[a][b] = sum / least * ROUNDED
        }
        return Bounds(middle, quotient)
    }

    /**
     * The largest of the (a, b)-th forward differences of the control points, moved by [middle] times their weights, as
     * lengths, and of their weights: each worked as the sum of signed binomial multiples it is, and taken larger by the
     * rounding its terms' sizes allow, so that it is never smaller than it is.
     */
    private fun differenced(a: Int, b: Int, middle: Vec3): Pair<Double, Double> {
        var most = 0.0
        var mostWeight = 0.0
        val terms = grid(a, b)
        grid(degreeU - a, degreeV - b).forEach { (i, j) ->
            val sums = DoubleArray(HOMOGENEOUS)
            var size = 0.0
            terms.forEach { (k, l) ->
                val times = (if ((a - k + b - l) % 2 == 0) 1.0 else -1.0) * choose(a, k) * choose(b, l)
                val w = at(i + k, j + l, AXES)
                for (c in 0 until AXES) {
                    val moved = at(i + k, j + l, c) - middle[c] * w
                    sums[c] += times * moved
                    size += abs(times * moved)
                }
                sums[AXES] += times * w
                size += abs(times * w)
            }
            // Each sum is off by no more than its terms' sizes times the rounding of as many additions as it has.
            val off = size * terms.size * 1.0.ulp
            most = max(most, sqrt(sums[0] * sums[0] + sums[1] * sums[1] + sums[2] * sums[2]) + off)
            mostWeight = max(mostWeight, abs(sums[AXES]) + off)
        }
        return most to mostWeight
    }

    /** Proven bounds on a patch's derivatives, [of] (a, b) for ∂ᵃᵤ∂ᵇᵥ S, the zeroth how far it reaches from [middle]. */
    class Bounds(val middle: Vec3, private val quotient: Array<DoubleArray>) {
        fun of(a: Int, b: Int): Double = quotient[a][b]
    }
}

/** Each order (a, b) of derivative up to [highest] all told, the lower orders all told first. */
private fun orders(highest: Int): List<Pair<Int, Int>> = (0..highest).flatMap { order -> (0..order).map { it to order - it } }

/** Each (i, j) from (0, 0) to ([lastI], [lastJ]). */
private fun grid(lastI: Int, lastJ: Int): List<Pair<Int, Int>> = (0..lastI).flatMap { i -> (0..lastJ).map { i to it } }

private operator fun Vec3.get(c: Int): Double = when (c) {
    0 -> x
    1 -> y
    else -> z
}

/**
 * de Casteljau's steps at the middle over [degree] + 1 weighted points [work], given number by number: each round's
 * first point handed to [first], the first half's r-th, and its last to [second], the second half's.
 */
private fun splitLine(work: DoubleArray, degree: Int, first: (Int, Int) -> Unit, second: (Int, Int) -> Unit) {
    for (r in 0..degree) {
        first(r, 0)
        second(degree - r, (degree - r) * HOMOGENEOUS)
        for (k in 0 until (degree - r) * HOMOGENEOUS) work[k] = (work[k] + work[k + HOMOGENEOUS]) * HALF
    }
}

/** This surface's knot spans, each a rational Bézier patch, row by row along u: every span of nonzero length once. */
internal fun BSplineSurface.spanPatches(): List<SpanPatch> {
    val clamped = clamped()
    val weightedNet = clamped.net.indices.map { i ->
        clamped.net[i].indices.map { j ->
            (clamped.weights?.get(i)?.get(j) ?: 1.0).let { w -> clamped.net[i][j].let { doubleArrayOf(it.x * w, it.y * w, it.z * w, w) } }
        }
    }
    // Along u each column of the net is a spline of its own, cut into its segments; then along v each row of those.
    val columns = weightedNet.first().indices.map { j -> segments(degreeU, clamped.knotsU, weightedNet.map { it[j] }) }
    val spansU = spansOf(clamped.knotsU, degreeU)
    val spansV = spansOf(clamped.knotsV, degreeV)
    return spansU.indices.flatMap { s ->
        val pieces = (0..degreeU).map { i -> segments(degreeV, clamped.knotsV, columns.map { it.second[s][i] }).second }
        spansV.indices.map { t ->
            val weighted = DoubleArray((degreeU + 1) * (degreeV + 1) * HOMOGENEOUS)
            for (i in 0..degreeU) {
                for (j in 0..degreeV) pieces[i][t][j].copyInto(weighted, (i * (degreeV + 1) + j) * HOMOGENEOUS)
            }
            SpanPatch(degreeU, degreeV, ParameterSpan(spansU[s].first, spansU[s].second, spansV[t].first, spansV[t].second), weighted)
        }
    }
}

/** The spans of nonzero length of a clamped spline of [degree] over [knots], each its start and end. */
private fun spansOf(knots: List<Double>, degree: Int): List<Pair<Double, Double>> =
    knots.subList(degree, knots.size - degree).zipWithNext().filter { (a, b) -> b > a }

/**
 * A clamped spline of [degree] over [knots] through [points] cut into its Bézier segments, each [degree] + 1 points,
 * one for each span of nonzero length in order (Piegl & Tiller, algorithm A5.6): each interior knot inserted until it
 * is written [degree] times, by convex sums of the points about it.
 */
private fun segments(degree: Int, knots: List<Double>, points: List<DoubleArray>): Pair<Int, List<List<DoubleArray>>> {
    val m = knots.size - 1
    val found = ArrayList<List<DoubleArray>>()
    var current = Array(degree + 1) { points[it].copyOf() }
    var next = Array(degree + 1) { DoubleArray(HOMOGENEOUS) }
    var a = degree
    var b = degree + 1
    while (b < m) {
        val start = b
        while (b < m && knots[b + 1] == knots[b]) b++
        val multiplicity = b - start + 1
        if (multiplicity < degree) {
            val numer = knots[b] - knots[a]
            val alphas = DoubleArray(degree - multiplicity) { numer / (knots[a + multiplicity + 1 + it] - knots[a]) }
            raise(current, alphas, multiplicity) { save -> if (b < m) current[degree].copyInto(next[save]) }
        }
        found += current.map { it.copyOf() }
        if (b < m) {
            for (i in maxOf(0, degree - multiplicity)..degree) points[b - degree + i].copyInto(next[i])
            current = next
            next = Array(degree + 1) { DoubleArray(HOMOGENEOUS) }
            a = b
            b++
        }
    }
    return degree to found
}

/**
 * The knot ending the segment [points] holds inserted until it is written its degree times, from [multiplicity]: each
 * round the points from the round's on made convex sums of each and the one before by [alphas], and the last handed to
 * [kept], the next segment's point at the round's place from its end.
 */
private fun raise(points: Array<DoubleArray>, alphas: DoubleArray, multiplicity: Int, kept: (Int) -> Unit) {
    val degree = points.size - 1
    val rounds = degree - multiplicity
    for (j in 1..rounds) {
        val s = multiplicity + j
        for (k in degree downTo s) {
            val alpha = alphas[k - s]
            for (c in 0 until HOMOGENEOUS) points[k][c] = alpha * points[k][c] + (1.0 - alpha) * points[k - 1][c]
        }
        kept(rounds - j)
    }
}

/** de Casteljau's steps at [t] over [degree] + 1 weighted points, given number by number: the weighted point there. */
private fun casteljau(points: DoubleArray, degree: Int, t: Double): DoubleArray {
    val work = points.copyOf()
    for (r in 1..degree) {
        for (i in 0..degree - r) {
            for (c in 0 until HOMOGENEOUS) {
                work[i * HOMOGENEOUS + c] =
                    (1.0 - t) * work[i * HOMOGENEOUS + c] + t * work[(i + 1) * HOMOGENEOUS + c]
            }
        }
    }
    return work.copyOf(HOMOGENEOUS)
}

private fun falling(n: Int, k: Int): Double = (0 until k).fold(1.0) { product, i -> product * (n - i) }

private fun choose(n: Int, k: Int): Double = falling(n, k) / falling(k, k)

private fun pow(x: Double, n: Int): Double = (0 until n).fold(1.0) { product, _ -> product * x }

private fun abs(x: Double) = kotlin.math.abs(x)

/** The numbers each control point is written in, x·w, y·w, z·w and w, and where its weight is among them, after its axes'. */
private const val HOMOGENEOUS = 4
private const val AXES = 3
private const val HALF = 0.5

/** How much a bound worked in floating point is taken larger, for the rounding of the sums it was worked from. */
private val ROUNDED = 1.0 + 64 * 1.0.ulp
