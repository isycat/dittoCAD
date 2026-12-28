package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.ulp

/*
 * A B-spline surface's knot spans, each as one rational Bézier patch (Piegl & Tiller, The NURBS Book, algorithm A5.6,
 * decomposing a spline into Bézier segments), and proven bounds on how far each reaches and how fast it turns: a
 * Bernstein sum lies within the hull of its coefficients. See docs/design/proven-span-bounds.md.
 */

/** A box of parameters, [fromU] to [toU] along u and [fromV] to [toV] along v. */
internal data class ParameterSpan(val fromU: Double, val toU: Double, val fromV: Double, val toV: Double) {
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
internal class SpanPatch(val degreeU: Int, val degreeV: Int, val span: ParameterSpan, internal val weighted: DoubleArray) {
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
        val first = DoubleArray(weighted.size)
        val second = DoubleArray(weighted.size)
        val degree = if (alongU) degreeU else degreeV
        val lines = if (alongU) across else degreeU + 1
        val step = if (alongU) across * HOMOGENEOUS else HOMOGENEOUS
        val lineStep = if (alongU) HOMOGENEOUS else across * HOMOGENEOUS
        val work = DoubleArray((degree + 1) * HOMOGENEOUS)
        for (line in 0 until lines) {
            val base = line * lineStep
            for (k in 0..degree) weighted.copyInto(work, k * HOMOGENEOUS, base + k * step, base + k * step + HOMOGENEOUS)
            for (r in 0..degree) {
                work.copyInto(first, base + r * step, 0, HOMOGENEOUS)
                val back = (degree - r) * HOMOGENEOUS
                work.copyInto(second, base + (degree - r) * step, back, back + HOMOGENEOUS)
                for (k in 0 until back) work[k] = (work[k] + work[k + HOMOGENEOUS]) * HALF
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
     * reaches from that point. Given [along], a unit direction, the bounds are of the patch's offset along it, (S − middle) · along,
     * and its derivatives: how fast it leaves a plane square to that direction, not how fast it moves.
     */
    fun bounds(highest: Int, along: Vec3? = null): Bounds = patchBounds(this, highest, along)

    /** Its polynomials to the second order ([quotientBounds]), worked once however many directions they are read along. */
    internal val numerators: Numerators by lazy { Numerators(this) }

    /** The least box holding the patch's points: its surface lies within their hull, its weights being positive. */
    fun hull(): Aabb {
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var minZ = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY
        var at = 0
        while (at < weighted.size) {
            val w = weighted[at + AXES]
            val x = weighted[at] / w
            val y = weighted[at + 1] / w
            val z = weighted[at + 2] / w
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
            at += HOMOGENEOUS
        }
        return Aabb(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))
    }

    val corners: List<Vec3>
        get() = listOf(0, degreeV, degreeU * across, degreeU * across + degreeV).map(::pointAt)

    private fun pointAt(k: Int): Vec3 = weighted[k * HOMOGENEOUS + AXES].let { w ->
        Vec3(weighted[k * HOMOGENEOUS] / w, weighted[k * HOMOGENEOUS + 1] / w, weighted[k * HOMOGENEOUS + 2] / w)
    }

    /**
     * The patch's derivatives at [u], [v] to the second order, [a] [b] for ∂ᵃᵤ∂ᵇᵥ S, the zeroth its point: the weighted
     * points' differences there, by de Casteljau's steps, and the quotient's by Leibniz' rule.
     */
    fun derivatives(u: Double, v: Double): Array<Array<Vec3>> {
        val du = span.toU - span.fromU
        val dv = span.toV - span.fromV
        val alongU = basis(degreeU, (u - span.fromU) / du, du)
        val alongV = basis(degreeV, (v - span.fromV) / dv, dv)
        // The weighted points' derivatives, (a, b) at (a * 3 + b) * 4, four numbers each: rows along v first, then across u.
        val h = DoubleArray((TWO + 1) * (TWO + 1) * HOMOGENEOUS)
        for (i in 0..degreeU) {
            for (b in 0..TWO) addRowOrder(i, b, alongU, alongV, h)
        }
        // The quotient's by Leibniz' rule, S W = N: each order less the lower orders' products, over W. Worked a number
        // at a time, as the points' arithmetic would, but with no point made between: 2.9 GB of the RC buggy's collision search.
        val weight = h[AXES]
        val w10 = h[sumAt(1, 0) + AXES]
        val w01 = h[sumAt(0, 1) + AXES]
        val w20 = h[sumAt(2, 0) + AXES]
        val w11 = h[sumAt(1, 1) + AXES]
        val w02 = h[sumAt(0, 2) + AXES]
        // S and its derivatives u, v, uu, uv and vv, three numbers each.
        val atU = AXES
        val atV = 2 * AXES
        val atUU = 3 * AXES
        val atUV = 4 * AXES
        val atVV = 5 * AXES
        val out = DoubleArray(atVV + AXES)
        for (k in 0 until AXES) {
            val s = h[k] / weight
            val su = (h[sumAt(1, 0) + k] - s * w10) / weight
            val sv = (h[sumAt(0, 1) + k] - s * w01) / weight
            out[k] = s
            out[atU + k] = su
            out[atV + k] = sv
            out[atUU + k] = (h[sumAt(2, 0) + k] - su * (TWO * w10) - s * w20) / weight
            out[atUV + k] = (h[sumAt(1, 1) + k] - su * w01 - sv * w10 - s * w11) / weight
            out[atVV + k] = (h[sumAt(0, 2) + k] - sv * (TWO * w01) - s * w02) / weight
        }
        return arrayOf(
            arrayOf(out.point(0), out.point(atV), out.point(atVV)),
            arrayOf(out.point(atU), out.point(atUV)),
            arrayOf(out.point(atUU)),
        )
    }

    private fun addRowOrder(i: Int, b: Int, alongU: DoubleArray, alongV: DoubleArray, h: DoubleArray) {
        var rx = 0.0
        var ry = 0.0
        var rz = 0.0
        var rw = 0.0
        val rowBase = i * across * HOMOGENEOUS
        val vBase = b * (degreeV + 1)
        for (j in 0 until across) {
            val from = rowBase + j * HOMOGENEOUS
            val v = alongV[vBase + j]
            rx += v * weighted[from]
            ry += v * weighted[from + 1]
            rz += v * weighted[from + 2]
            rw += v * weighted[from + AXES]
        }
        val strideU = degreeU + 1
        for (a in 0..TWO - b) {
            val t = alongU[a * strideU + i]
            val to = (a * (TWO + 1) + b) * HOMOGENEOUS
            h[to] += t * rx
            h[to + 1] += t * ry
            h[to + 2] += t * rz
            h[to + AXES] += t * rw
        }
    }

    /** The longest line of the net along u, and along v: each no shorter than the patch's curves that way between its sides. */
    fun netLengths(): Pair<Double, Double> {
        var alongU = 0.0
        for (j in 0..degreeV) {
            var sum = 0.0
            for (i in 0 until degreeU) sum += pointDistance(i * across + j, (i + 1) * across + j)
            if (sum > alongU) alongU = sum
        }
        var alongV = 0.0
        for (i in 0..degreeU) {
            var sum = 0.0
            val base = i * across
            for (j in 0 until degreeV) sum += pointDistance(base + j, base + j + 1)
            if (sum > alongV) alongV = sum
        }
        return alongU to alongV
    }

    private fun pointDistance(first: Int, second: Int): Double {
        val a = first * HOMOGENEOUS
        val b = second * HOMOGENEOUS
        val wa = weighted[a + AXES]
        val wb = weighted[b + AXES]
        val dx = weighted[b] / wb - weighted[a] / wa
        val dy = weighted[b + 1] / wb - weighted[a + 1] / wa
        val dz = weighted[b + 2] / wb - weighted[a + 2] / wa
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** The same patch, its points shared, with nothing worked of it yet: what a piece of it works is not kept by it. */
    fun fresh(): SpanPatch = SpanPatch(degreeU, degreeV, span, weighted)

    /** The patch with its parameters' roles swapped: u for v and v for u. */
    fun transposed(): SpanPatch {
        val swapped = DoubleArray(weighted.size)
        for (i in 0..degreeU) {
            for (j in 0..degreeV) {
                weighted.copyInto(
                    swapped,
                    (j * (degreeU + 1) + i) * HOMOGENEOUS,
                    (i * across + j) * HOMOGENEOUS,
                    (i * across + j + 1) * HOMOGENEOUS,
                )
            }
        }
        return SpanPatch(degreeV, degreeU, ParameterSpan(span.fromV, span.toV, span.fromU, span.toU), swapped)
    }

    /**
     * The point the side of the patch where v is its span's end ([atEnd]) or start closes to, all of that side's points
     * within [within] of it; null where they do not.
     */
    fun closingAlongV(atEnd: Boolean, within: Double): Vec3? {
        val j = if (atEnd) degreeV else 0
        val pole = pointAt(j)
        return pole.takeIf { degreeV > 0 && (0..degreeU).all { pointAt(it * across + j).distanceTo(pole) <= within } }
    }

    /**
     * T of S − [pole] = (v − v₀) T, where the side of the patch at v₀, its span's end ([atEnd]) or start, closes to
     * [pole]: the numerator less the pole times the weight has that side's coefficients nothing, and so the factor
     * v − v₀, and what is left, one degree less in v, is raised again to the patch's degree over the same weights.
     */
    fun factored(atEnd: Boolean, pole: Vec3): SpanPatch {
        val q = degreeV
        val dv = span.toV - span.fromV
        val out = DoubleArray(weighted.size)
        for (i in 0..degreeU) {
            val moved = { j: Int -> Vec3(at(i, j, 0), at(i, j, 1), at(i, j, 2)) - pole * at(i, j, AXES) }
            // Bernstein's B_j of degree q is t (or 1 − t) times q / j (or q / (q − j)) times B_(j−1) (or B_j) of degree q − 1.
            val lower = List(q) { j -> if (atEnd) moved(j) * (-q / ((q - j) * dv)) else moved(j + 1) * (q / ((j + 1) * dv)) }
            for (j in 0..q) {
                val share = j.toDouble() / q
                val raised = (if (j > 0) lower[j - 1] * share else Vec3.ZERO) + (if (j < q) lower[j] * (1.0 - share) else Vec3.ZERO)
                val k = (i * across + j) * HOMOGENEOUS
                out[k] = raised.x
                out[k + 1] = raised.y
                out[k + 2] = raised.z
                out[k + AXES] = at(i, j, AXES)
            }
        }
        return SpanPatch(degreeU, degreeV, span, out)
    }

    /** Proven bounds on a patch's derivatives, [of] (a, b) for ∂ᵃᵤ∂ᵇᵥ S, the zeroth how far it reaches from [middle]. */
    class Bounds(val middle: Vec3, private val quotient: Array<DoubleArray>) {
        fun of(a: Int, b: Int): Double = quotient[a][b]
    }
}

/** Proven bounds on [patch]'s derivatives up to [highest] all told, without a direction or along unit [along]. */
private fun patchBounds(patch: SpanPatch, highest: Int, along: Vec3?): SpanPatch.Bounds {
    val middle = patch.point(patch.span.middleU, patch.span.middleV)
    val du = patch.span.toU - patch.span.fromU
    val dv = patch.span.toV - patch.span.fromV
    val numerator = Array(highest + 1) { DoubleArray(highest + 1) }
    val weight = Array(highest + 1) { DoubleArray(highest + 1) }
    for (order in 0..highest) {
        for (a in 0..order) {
            val b = order - a
            if (a > patch.degreeU || b > patch.degreeV) continue
            val scale = falling(patch.degreeU, a) * falling(patch.degreeV, b) / (pow(du, a) * pow(dv, b))
            val (n, w) = patchDifferenced(patch, a, b, middle, along)
            numerator[a][b] = n * scale
            weight[a][b] = w * scale
        }
    }
    return SpanPatch.Bounds(middle, patchQuotientBounds(highest, numerator, weight, patchLeastWeight(patch)))
}

/** Both [SpanPatch.bounds] without a direction and along unit [along], computed in one pass over the patch's differences. */
internal fun SpanPatch.boundsAndAlong(highest: Int, along: Vec3): Pair<SpanPatch.Bounds, SpanPatch.Bounds> {
    val middle = point(span.middleU, span.middleV)
    val du = span.toU - span.fromU
    val dv = span.toV - span.fromV
    val numAll = Array(highest + 1) { DoubleArray(highest + 1) }
    val numAlong = Array(highest + 1) { DoubleArray(highest + 1) }
    val weight = Array(highest + 1) { DoubleArray(highest + 1) }
    for (order in 0..highest) {
        for (a in 0..order) {
            val b = order - a
            if (a > degreeU || b > degreeV) continue
            val scale = falling(degreeU, a) * falling(degreeV, b) / (pow(du, a) * pow(dv, b))
            val (nAll, nAlong, w) = patchDifferencedBoth(this, a, b, middle, along)
            numAll[a][b] = nAll * scale
            numAlong[a][b] = nAlong * scale
            weight[a][b] = w * scale
        }
    }
    val least = patchLeastWeight(this)
    return SpanPatch.Bounds(middle, patchQuotientBounds(highest, numAll, weight, least)) to
        SpanPatch.Bounds(middle, patchQuotientBounds(highest, numAlong, weight, least))
}

private fun patchLeastWeight(patch: SpanPatch): Double {
    var least = Double.POSITIVE_INFINITY
    val w = patch.weighted
    for (k in 0 until w.size / HOMOGENEOUS) least = min(least, w[k * HOMOGENEOUS + AXES])
    check(least > 0.0) { "a span's weights are positive" }
    return least
}

private fun patchQuotientBounds(
    highest: Int,
    numerator: Array<DoubleArray>,
    weight: Array<DoubleArray>,
    least: Double,
): Array<DoubleArray> {
    val quotient = Array(highest + 1) { DoubleArray(highest + 1) }
    for (order in 0..highest) {
        for (a in 0..order) {
            val b = order - a
            quotient[a][b] = (numerator[a][b] + patchLowerQuotient(order, a, b, quotient, weight)) / least * ROUNDED
        }
    }
    return quotient
}

private fun patchLowerQuotient(order: Int, a: Int, b: Int, quotient: Array<DoubleArray>, weight: Array<DoubleArray>): Double {
    var lower = 0.0
    for (lowerOrder in 0 until order) {
        val startC = max(0, lowerOrder - b)
        val endC = min(a, lowerOrder)
        for (c in startC..endC) {
            val d = lowerOrder - c
            lower += choose(a, c) * choose(b, d) * quotient[c][d] * weight[a - c][b - d]
        }
    }
    return lower
}

private fun patchDifferencedBoth(patch: SpanPatch, a: Int, b: Int, middle: Vec3, along: Vec3): Triple<Double, Double, Double> {
    var mostAll = 0.0
    var mostAlong = 0.0
    var mostWeight = 0.0
    val ulpScale = (a + 1) * (b + 1) * 1.0.ulp
    val scan = PatchDiffScan(patch, a, b, middle)
    for (i in 0..patch.degreeU - a) {
        for (j in 0..patch.degreeV - b) {
            scan.accumulate(i, j)
            val off = scan.size * ulpScale
            mostAll = max(mostAll, sqrt(scan.sx * scan.sx + scan.sy * scan.sy + scan.sz * scan.sz) + off)
            mostAlong = max(mostAlong, abs(scan.sx * along.x + scan.sy * along.y + scan.sz * along.z) + off)
            mostWeight = max(mostWeight, abs(scan.sw) + off)
        }
    }
    return Triple(mostAll, mostAlong, mostWeight)
}

private fun patchDifferenced(patch: SpanPatch, a: Int, b: Int, middle: Vec3, along: Vec3?): Pair<Double, Double> {
    var most = 0.0
    var mostWeight = 0.0
    val ulpScale = (a + 1) * (b + 1) * 1.0.ulp
    val scan = PatchDiffScan(patch, a, b, middle)
    for (i in 0..patch.degreeU - a) {
        for (j in 0..patch.degreeV - b) {
            scan.accumulate(i, j)
            val off = scan.size * ulpScale
            val mag = if (along == null) {
                sqrt(scan.sx * scan.sx + scan.sy * scan.sy + scan.sz * scan.sz)
            } else {
                abs(scan.sx * along.x + scan.sy * along.y + scan.sz * along.z)
            }
            most = max(most, mag + off)
            mostWeight = max(mostWeight, abs(scan.sw) + off)
        }
    }
    return most to mostWeight
}

private class PatchDiffScan(patch: SpanPatch, private val a: Int, private val b: Int, middle: Vec3) {
    private val weighted = patch.weighted
    private val across = patch.degreeV + 1
    private val mx = middle.x
    private val my = middle.y
    private val mz = middle.z
    private val chooseA = binomials(a)
    private val chooseB = binomials(b)
    var sx = 0.0
    var sy = 0.0
    var sz = 0.0
    var sw = 0.0
    var size = 0.0

    fun accumulate(i: Int, j: Int) {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        var wSum = 0.0
        var absSum = 0.0
        for (k in 0..a) {
            val ca = chooseA[k]
            val rowStart = (i + k) * across + j
            for (l in 0..b) {
                val times = (if ((a - k + b - l) and 1 == 0) 1.0 else -1.0) * ca * chooseB[l]
                val idx = (rowStart + l) * HOMOGENEOUS
                val w = weighted[idx + AXES]
                val tx = times * (weighted[idx] - mx * w)
                val ty = times * (weighted[idx + 1] - my * w)
                val tz = times * (weighted[idx + 2] - mz * w)
                val tw = times * w
                x += tx
                y += ty
                z += tz
                wSum += tw
                absSum += abs(tx)
                absSum += abs(ty)
                absSum += abs(tz)
                absSum += abs(tw)
            }
        }
        sx = x
        sy = y
        sz = z
        sw = wSum
        size = absSum
    }
}

/** A patch's point and first derivatives along u and v at a parameter pair. */
internal class PatchFirstOrder(val point: Vec3, val du: Vec3, val dv: Vec3)

/** This patch's point and first derivatives at [u], [v] without computing second derivatives. */
internal fun SpanPatch.pointAndSlopes(u: Double, v: Double): PatchFirstOrder {
    val duSpan = span.toU - span.fromU
    val dvSpan = span.toV - span.fromV
    val alongU = basisFirstOrder(degreeU, (u - span.fromU) / duSpan, duSpan)
    val alongV = basisFirstOrder(degreeV, (v - span.fromV) / dvSpan, dvSpan)
    val across = degreeV + 1
    val nU = degreeU + 1
    val rows = DoubleArray(2 * HOMOGENEOUS)
    val h = DoubleArray(AXES * HOMOGENEOUS)
    for (i in 0..degreeU) {
        rows.fill(0.0)
        val rowBase = i * across * HOMOGENEOUS
        for (j in 0 until across) {
            val from = rowBase + j * HOMOGENEOUS
            val b0 = alongV[j]
            val b1 = alongV[across + j]
            for (c in 0 until HOMOGENEOUS) {
                val value = weighted[from + c]
                rows[c] += b0 * value
                rows[HOMOGENEOUS + c] += b1 * value
            }
        }
        val a0 = alongU[i]
        val a1 = alongU[nU + i]
        for (c in 0 until HOMOGENEOUS) {
            val r0 = rows[c]
            h[c] += a0 * r0
            h[HOMOGENEOUS + c] += a0 * rows[HOMOGENEOUS + c]
            h[2 * HOMOGENEOUS + c] += a1 * r0
        }
    }
    val w = h[AXES]
    val wv = h[HOMOGENEOUS + AXES]
    val wu = h[2 * HOMOGENEOUS + AXES]
    val px = h[0] / w
    val py = h[1] / w
    val pz = h[2] / w
    return PatchFirstOrder(
        Vec3(px, py, pz),
        Vec3((h[2 * HOMOGENEOUS] - px * wu) / w, (h[2 * HOMOGENEOUS + 1] - py * wu) / w, (h[2 * HOMOGENEOUS + 2] - pz * wu) / w),
        Vec3((h[HOMOGENEOUS] - px * wv) / w, (h[HOMOGENEOUS + 1] - py * wv) / w, (h[HOMOGENEOUS + 2] - pz * wv) / w),
    )
}

/** Bernstein's polynomials of [degree] at [s] over [width] and their first derivatives: value at [0..degree], slope at [n..2n-1]. */
private fun basisFirstOrder(degree: Int, s: Double, width: Double): DoubleArray {
    val n = degree + 1
    val out = DoubleArray(2 * n)
    if (degree == 0) {
        out[0] = 1.0
        return out
    }
    var prev = DoubleArray(n)
    var cur = DoubleArray(n)
    prev[0] = 1.0
    val oneMinus = 1.0 - s
    for (d in 1 until degree) {
        cur[0] = oneMinus * prev[0]
        for (i in 1 until d) cur[i] = oneMinus * prev[i] + s * prev[i - 1]
        cur[d] = s * prev[d - 1]
        val swap = prev
        prev = cur
        cur = swap
    }
    out[0] = oneMinus * prev[0]
    for (i in 1 until degree) out[i] = oneMinus * prev[i] + s * prev[i - 1]
    out[degree] = s * prev[degree - 1]
    val scale = degree.toDouble() / width
    out[n] = -scale * prev[0]
    for (i in 1 until degree) out[n + i] = scale * (prev[i - 1] - prev[i])
    out[n + degree] = scale * prev[degree - 1]
    return out
}

/**
 * Bernstein's polynomials of [degree] at [s] of a span [width] wide, and their first and second derivatives along the
 * span: the k-th of the i-th at k (degree + 1) + i, by Cox–de Boor's steps over the lower degrees. Each degree's a row
 * of one array, not an array each: 4.2 GB of the RC buggy's collision search.
 */
private fun basis(degree: Int, s: Double, width: Double): DoubleArray {
    val n = degree + 1
    // The d-th degree's i-th at d n + i.
    val byDegree = DoubleArray(n * n)
    byDegree[0] = 1.0
    for (d in 1..degree) {
        for (i in 0..d) {
            byDegree[d * n + i] =
                (if (i < d) (1.0 - s) * byDegree[(d - 1) * n + i] else 0.0) + (if (i > 0) s * byDegree[(d - 1) * n + i - 1] else 0.0)
        }
    }
    val out = DoubleArray((TWO + 1) * n)
    byDegree.copyInto(out, 0, degree * n, degree * n + n)
    // B'_i = n (B_{i−1} − B_i) of the degree below, and B''_i likewise of those, each over the width.
    for (order in 1..min(TWO, degree)) {
        val below = degree - order
        val scale = falling(degree, order) / pow(width, order)
        for (i in 0..degree) {
            out[order * n + i] = scale * differenced(byDegree, below * n, below + 1, order, i)
        }
    }
    return out
}

/**
 * The [order]-th difference at [i] of the [size] numbers from [from] of [numbers], a lower degree's basis functions,
 * each signed and counted as often as it enters. Summed in a loop of numbers: a sum over a range boxed each, 1.4 GB of
 * the RC buggy's collision search.
 */
private fun differenced(numbers: DoubleArray, from: Int, size: Int, order: Int, i: Int): Double {
    var sum = 0.0
    for (k in 0..order) {
        val at = i - k
        sum += if (at >= 0 && at < size) (if ((order - k) % 2 == 0) 1.0 else -1.0) * choose(order, k) * numbers[from + at] else 0.0
    }
    return sum
}

/** Where the (a, b) derivative of the weighted point starts among [SpanPatch.derivatives]' sums, four numbers each. */
private fun sumAt(a: Int, b: Int) = (a * (TWO + 1) + b) * HOMOGENEOUS

/** The point of three numbers from [from]. */
private fun DoubleArray.point(from: Int) = Vec3(this[from], this[from + 1], this[from + 2])

/** This surface's knot spans' patches ([spanPatches]), made once for it and every copy of it ([ShapeRead]). */
internal val BSplineSurface.spans: List<SpanPatch>
    get() = shapeRead.spans ?: spanPatches().also { shapeRead.spans = it }

/** How many surfaces' knot spans were made into patches: counted work. */
internal object SpanPatchWork {
    var made = 0L
}

/** The control point (i, j) of a patch of weight one all over ([polynomialPatch]). */
internal fun SpanPatch.controlPoint(i: Int, j: Int): Vec3 = ((i * (degreeV + 1) + j) * HOMOGENEOUS).let { k ->
    Vec3(weighted[k], weighted[k + 1], weighted[k + 2])
}

/** The patch of degrees [degreeU] by [degreeV] over [span] whose control point (i, j) is [at] of them, of weight one. */
internal fun polynomialPatch(degreeU: Int, degreeV: Int, span: ParameterSpan, at: (Int, Int) -> Vec3): SpanPatch {
    val weighted = DoubleArray((degreeU + 1) * (degreeV + 1) * HOMOGENEOUS)
    for (i in 0..degreeU) {
        for (j in 0..degreeV) {
            val (p, k) = at(i, j) to (i * (degreeV + 1) + j) * HOMOGENEOUS
            weighted[k] = p.x
            weighted[k + 1] = p.y
            weighted[k + 2] = p.z
            weighted[k + AXES] = 1.0
        }
    }
    return SpanPatch(degreeU, degreeV, span, weighted)
}

/** This surface's knot spans, each a rational Bézier patch, row by row along u: every span of nonzero length once. */
internal fun BSplineSurface.spanPatches(): List<SpanPatch> {
    SpanPatchWork.made++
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

/**
 * The very surface over [part], a box of parameters within its span, as a patch of its own: de Casteljau's steps cut
 * each line of its weighted points at the box's ends. Its bounds are those of that part alone.
 */
internal fun SpanPatch.within(part: ParameterSpan): SpanPatch {
    val out = weighted.copyOf()
    val across = degreeV + 1
    val lines = listOf(
        Triple(degreeU, (part.fromU - span.fromU) / (span.toU - span.fromU), (part.toU - span.fromU) / (span.toU - span.fromU)),
        Triple(degreeV, (part.fromV - span.fromV) / (span.toV - span.fromV), (part.toV - span.fromV) / (span.toV - span.fromV)),
    )
    lines.forEachIndexed { way, (degree, from, to) ->
        val index = { line: Int, k: Int -> if (way == 0) (k * across + line) * HOMOGENEOUS else (line * across + k) * HOMOGENEOUS }
        for (line in 0 until if (way == 0) across else degreeU + 1) {
            val work = DoubleArray((degree + 1) * HOMOGENEOUS) { out[index(line, it / HOMOGENEOUS) + it % HOMOGENEOUS] }
            // The part before [to], then of that the part after [from], its share of it.
            cutLine(work, degree, to, keepFirst = true)
            if (to > 0.0) cutLine(work, degree, from / to, keepFirst = false)
            for (k in 0..degree) work.copyInto(out, index(line, k), k * HOMOGENEOUS, (k + 1) * HOMOGENEOUS)
        }
    }
    return SpanPatch(degreeU, degreeV, part, out)
}

/**
 * de Casteljau's steps at [t] over [degree] + 1 weighted points [work], given number by number, written back as the
 * points of the line before [t] ([keepFirst]) or after it.
 */
private fun cutLine(work: DoubleArray, degree: Int, t: Double, keepFirst: Boolean) {
    val rounds = Array(degree + 1) { r -> DoubleArray((degree + 1 - r) * HOMOGENEOUS) }
    work.copyInto(rounds[0])
    for (r in 1..degree) {
        for (k in 0 until (degree + 1 - r) * HOMOGENEOUS) rounds[r][k] = (1.0 - t) * rounds[r - 1][k] + t * rounds[r - 1][k + HOMOGENEOUS]
    }
    // Before t the r-th point is the first of round r; after it, the r-th of round degree − r.
    for (r in 0..degree) {
        val (round, at) = if (keepFirst) rounds[r] to 0 else rounds[degree - r] to r * HOMOGENEOUS
        round.copyInto(work, r * HOMOGENEOUS, at, at + HOMOGENEOUS)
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

private fun falling(n: Int, k: Int): Double {
    var product = 1.0
    for (i in 0 until k) product *= (n - i)
    return product
}

private fun choose(n: Int, k: Int): Double = binomials(n)[k]

private fun pow(x: Double, n: Int): Double {
    var product = 1.0
    for (i in 0 until n) product *= x
    return product
}

private fun abs(x: Double) = kotlin.math.abs(x)

/** The numbers each control point is written in, x·w, y·w, z·w and w, and where its weight is among them, after its axes'. */
private const val HOMOGENEOUS = 4
private const val AXES = 3
private const val HALF = 0.5

/** The derivatives worked at a point: a bend asks the second. */
private const val TWO = 2

/** How much a bound worked in floating point is taken larger, for the rounding of the sums it was worked from. */
private val ROUNDED = 1.0 + 64 * 1.0.ulp

/** How far along [axis], a unit direction, the patch's points reach, least and most: its surface lies between. */
internal fun SpanPatch.reachAlong(axis: Vec3): Pair<Double, Double> {
    var least = Double.POSITIVE_INFINITY
    var most = Double.NEGATIVE_INFINITY
    for (k in 0 until weighted.size / HOMOGENEOUS) {
        val at = k * HOMOGENEOUS
        val along = (weighted[at] * axis.x + weighted[at + 1] * axis.y + weighted[at + 2] * axis.z) / weighted[at + AXES]
        least = min(least, along)
        most = max(most, along)
    }
    return least to most
}

/**
 * This surface's highest point along [axis], a unit direction, to within [within]: of its knot spans, those whose
 * points reach no higher than a point of the surface already found are let go, and the one reaching highest is halved
 * across its longer side, its middle and corners points found, until it reaches no more than [within] above the highest found.
 * A Bernstein sum lies within the hull of its coefficients, and halving draws them in to the surface.
 */
internal fun BSplineSurface.highestAlong(axis: Vec3, within: Double): Vec3 {
    val highest = { patch: SpanPatch -> (patch.corners + patch.point(patch.span.middleU, patch.span.middleV)).maxBy { it dot axis } }
    var best = spans.map(highest).maxBy { it dot axis }
    var bestAlong = best dot axis
    val domainU = spanU.endInclusive - spanU.start
    val domainV = spanV.endInclusive - spanV.start
    val open = spans.mapNotNullTo(ArrayList()) { patch ->
        val reach = patch.reachAlong(axis).second
        (patch to reach).takeIf { reach > bestAlong + within }
    }
    while (open.isNotEmpty()) {
        stillWanted()
        val top = open.indices.maxBy { open[it].second }
        val (patch, reach) = open.removeAt(top)
        if (reach - bestAlong <= within) break
        val (alongU, alongV) = patch.netLengths()
        val span = patch.span
        // Halved no further than its parameters part: a span a parameter's last digit wide holds one point.
        val longer = alongU >= alongV
        val width = if (longer) span.toU - span.fromU else span.toV - span.fromV
        val scale = if (longer) maxOf(abs(span.fromU), abs(span.toU), domainU) else maxOf(abs(span.fromV), abs(span.toV), domainV)
        if (width <= scale.ulp * 2) continue
        var improved = false
        patch.halved(longer).toList().forEach { half ->
            val at = highest(half)
            val along = at dot axis
            if (along > bestAlong) {
                best = at
                bestAlong = along
                improved = true
            }
            val halfReach = half.reachAlong(axis).second
            if (halfReach > bestAlong + within) open += half to halfReach
        }
        if (improved) open.removeAll { it.second <= bestAlong + within }
    }
    return best
}
