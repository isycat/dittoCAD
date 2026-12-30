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
        val nU = degreeU + 1
        val rowStride = across * HOMOGENEOUS
        val rowsSize = nU * HOMOGENEOUS
        val scratch = evaluationScratch(rowsSize + rowStride)
        for (i in 0..degreeU) {
            weighted.copyInto(scratch, rowsSize, i * rowStride, (i + 1) * rowStride)
            casteljauInPlace(scratch, rowsSize, degreeV, t)
            scratch.copyInto(scratch, i * HOMOGENEOUS, rowsSize, rowsSize + HOMOGENEOUS)
        }
        casteljauInPlace(scratch, 0, degreeU, s)
        val w = scratch[AXES]
        return Vec3(scratch[0] / w, scratch[1] / w, scratch[2] / w)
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
        val work = evaluationScratch((degree + 1) * HOMOGENEOUS)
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
        return Aabb(minX, minY, minZ, maxX, maxY, maxZ)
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
        val hOffset = weightedDerivativesIntoScratch(this, u, v)
        val outOffset = hOffset + (TWO + 1) * (TWO + 1) * HOMOGENEOUS
        val scratch = evaluationScratch(outOffset + (TWO + 1) * TWO * AXES)
        quotientDerivatives(scratch, hOffset, scratch, outOffset)
        val atU = outOffset + AXES
        val atV = outOffset + 2 * AXES
        val atUU = outOffset + 3 * AXES
        val atUV = outOffset + 4 * AXES
        val atVV = outOffset + 5 * AXES
        return arrayOf(
            arrayOf(scratch.point(outOffset), scratch.point(atV), scratch.point(atVV)),
            arrayOf(scratch.point(atU), scratch.point(atUV)),
            arrayOf(scratch.point(atUU)),
        )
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
    val across = degreeV + 1
    val nU = degreeU + 1
    val alongVOffset = 2 * nU
    val rowsOffset = alongVOffset + 2 * across
    val hOffset = rowsOffset + 2 * HOMOGENEOUS
    val tmpOffset = hOffset + AXES * HOMOGENEOUS
    val scratch = evaluationScratch(tmpOffset + 2 * max(nU, across))
    scratch.basisFirstOrderInto(degreeU, (u - span.fromU) / duSpan, duSpan, 0, tmpOffset)
    scratch.basisFirstOrderInto(degreeV, (v - span.fromV) / dvSpan, dvSpan, alongVOffset, tmpOffset)
    scratch.fill(0.0, hOffset, hOffset + AXES * HOMOGENEOUS)
    for (i in 0..degreeU) {
        val a0 = scratch[i]
        val a1 = scratch[nU + i]
        if (a0 == 0.0 && a1 == 0.0) continue
        accumulateFirstOrderRow(i, scratch, alongVOffset, rowsOffset, hOffset)
    }
    return firstOrderFromScratch(scratch, hOffset)
}

private fun SpanPatch.accumulateFirstOrderRow(i: Int, scratch: DoubleArray, alongVOffset: Int, rowsOffset: Int, hOffset: Int) {
    val across = degreeV + 1
    val nU = degreeU + 1
    scratch.fill(0.0, rowsOffset, rowsOffset + 2 * HOMOGENEOUS)
    val rowBase = i * across * HOMOGENEOUS
    for (j in 0 until across) {
        val b0 = scratch[alongVOffset + j]
        val b1 = scratch[alongVOffset + across + j]
        if (b0 == 0.0 && b1 == 0.0) continue
        val from = rowBase + j * HOMOGENEOUS
        for (c in 0 until HOMOGENEOUS) {
            val value = weighted[from + c]
            scratch[rowsOffset + c] += b0 * value
            scratch[rowsOffset + HOMOGENEOUS + c] += b1 * value
        }
    }
    val a0 = scratch[i]
    val a1 = scratch[nU + i]
    for (c in 0 until HOMOGENEOUS) {
        val r0 = scratch[rowsOffset + c]
        scratch[hOffset + c] += a0 * r0
        scratch[hOffset + HOMOGENEOUS + c] += a0 * scratch[rowsOffset + HOMOGENEOUS + c]
        scratch[hOffset + 2 * HOMOGENEOUS + c] += a1 * r0
    }
}

private fun firstOrderFromScratch(scratch: DoubleArray, hOffset: Int): PatchFirstOrder {
    val w = scratch[hOffset + AXES]
    val vBase = hOffset + HOMOGENEOUS
    val uBase = hOffset + 2 * HOMOGENEOUS
    val wv = scratch[vBase + AXES]
    val wu = scratch[uBase + AXES]
    val px = scratch[hOffset] / w
    val py = scratch[hOffset + 1] / w
    val pz = scratch[hOffset + 2] / w
    return PatchFirstOrder(
        Vec3(px, py, pz),
        Vec3((scratch[uBase] - px * wu) / w, (scratch[uBase + 1] - py * wu) / w, (scratch[uBase + 2] - pz * wu) / w),
        Vec3((scratch[vBase] - px * wv) / w, (scratch[vBase + 1] - py * wv) / w, (scratch[vBase + 2] - pz * wv) / w),
    )
}

/**
 * This patch's point and derivatives to the second order at [u], [v] written flat into [out]:
 * S, S_u, S_v, S_uu, S_uv, S_vv, three numbers each (18 numbers in all), with no heap allocations.
 */
internal fun SpanPatch.derivativesInto(u: Double, v: Double, out: DoubleArray) {
    val hOffset = weightedDerivativesIntoScratch(this, u, v)
    val scratch = evaluationScratch(hOffset + (TWO + 1) * (TWO + 1) * HOMOGENEOUS)
    quotientDerivatives(scratch, hOffset, out, 0)
}

private fun weightedDerivativesIntoScratch(patch: SpanPatch, u: Double, v: Double): Int {
    val span = patch.span
    val du = span.toU - span.fromU
    val dv = span.toV - span.fromV
    val nU = patch.degreeU + 1
    val nV = patch.degreeV + 1
    val alongUSize = (TWO + 1) * nU
    val alongVSize = (TWO + 1) * nV
    val hOffset = alongUSize + alongVSize
    val hSize = (TWO + 1) * (TWO + 1) * HOMOGENEOUS
    val tmpOffset = hOffset + hSize
    val tmpSize = max(max(nU * nU, nV * nV), (TWO + 1) * TWO * AXES)
    val scratch = evaluationScratch(tmpOffset + tmpSize)
    scratch.basisInto(patch.degreeU, (u - span.fromU) / du, du, 0, tmpOffset)
    scratch.basisInto(patch.degreeV, (v - span.fromV) / dv, dv, alongUSize, tmpOffset)
    scratch.fill(0.0, hOffset, hOffset + hSize)
    for (i in 0..patch.degreeU) {
        if (scratch[i] == 0.0 && scratch[nU + i] == 0.0 && scratch[TWO * nU + i] == 0.0) continue
        for (b in 0..TWO) patch.addRowOrderScratch(i, b, scratch, alongUSize, hOffset)
    }
    return hOffset
}

private fun SpanPatch.addRowOrderScratch(i: Int, b: Int, scratch: DoubleArray, alongVOffset: Int, hOffset: Int) {
    val nU = degreeU + 1
    val nV = degreeV + 1
    var rx = 0.0
    var ry = 0.0
    var rz = 0.0
    var rw = 0.0
    val rowBase = i * nV * HOMOGENEOUS
    val vBase = alongVOffset + b * nV
    for (j in 0 until nV) {
        val v = scratch[vBase + j]
        if (v == 0.0) continue
        val from = rowBase + j * HOMOGENEOUS
        rx += v * weighted[from]
        ry += v * weighted[from + 1]
        rz += v * weighted[from + 2]
        rw += v * weighted[from + AXES]
    }
    for (a in 0..TWO - b) {
        val t = scratch[a * nU + i]
        if (t == 0.0) continue
        val to = hOffset + (a * (TWO + 1) + b) * HOMOGENEOUS
        scratch[to] += t * rx
        scratch[to + 1] += t * ry
        scratch[to + 2] += t * rz
        scratch[to + AXES] += t * rw
    }
}

private fun quotientDerivatives(h: DoubleArray, hOffset: Int, out: DoubleArray, outOffset: Int) {
    val weight = h[hOffset + AXES]
    val o10 = hOffset + sumAt(1, 0)
    val o01 = hOffset + sumAt(0, 1)
    val o20 = hOffset + sumAt(2, 0)
    val o11 = hOffset + sumAt(1, 1)
    val o02 = hOffset + sumAt(0, 2)
    val w10 = h[o10 + AXES]
    val w01 = h[o01 + AXES]
    val w20 = h[o20 + AXES]
    val w11 = h[o11 + AXES]
    val w02 = h[o02 + AXES]
    val atU = outOffset + AXES
    val atV = outOffset + 2 * AXES
    val atUU = outOffset + 3 * AXES
    val atUV = outOffset + 4 * AXES
    val atVV = outOffset + 5 * AXES
    for (k in 0 until AXES) {
        val s = h[hOffset + k] / weight
        val su = (h[o10 + k] - s * w10) / weight
        val sv = (h[o01 + k] - s * w01) / weight
        out[outOffset + k] = s
        out[atU + k] = su
        out[atV + k] = sv
        out[atUU + k] = (h[o20 + k] - su * (TWO * w10) - s * w20) / weight
        out[atUV + k] = (h[o11 + k] - su * w01 - sv * w10 - s * w11) / weight
        out[atVV + k] = (h[o02 + k] - sv * (TWO * w01) - s * w02) / weight
    }
}

/** Bernstein's polynomials of [degree] at [s] over [width] and their first derivatives written into this array from [outOffset]. */
private fun DoubleArray.basisFirstOrderInto(degree: Int, s: Double, width: Double, outOffset: Int, tmpOffset: Int) {
    val n = degree + 1
    if (degree == 0) {
        this[outOffset] = 1.0
        this[outOffset + 1] = 0.0
        return
    }
    var prevOff = tmpOffset
    var curOff = tmpOffset + n
    this[prevOff] = 1.0
    val oneMinus = 1.0 - s
    for (d in 1 until degree) {
        this[curOff] = oneMinus * this[prevOff]
        for (i in 1 until d) this[curOff + i] = oneMinus * this[prevOff + i] + s * this[prevOff + i - 1]
        this[curOff + d] = s * this[prevOff + d - 1]
        val swap = prevOff
        prevOff = curOff
        curOff = swap
    }
    this[outOffset] = oneMinus * this[prevOff]
    for (i in 1 until degree) this[outOffset + i] = oneMinus * this[prevOff + i] + s * this[prevOff + i - 1]
    this[outOffset + degree] = s * this[prevOff + degree - 1]
    val scale = degree.toDouble() / width
    val slopeOff = outOffset + n
    this[slopeOff] = -scale * this[prevOff]
    for (i in 1 until degree) this[slopeOff + i] = scale * (this[prevOff + i - 1] - this[prevOff + i])
    this[slopeOff + degree] = scale * this[prevOff + degree - 1]
}

/**
 * Bernstein's polynomials of [degree] at [s] of a span [width] wide, and their first and second derivatives written into
 * this array at [outOffset], using [tmpOffset] for lower degrees.
 */
private fun DoubleArray.basisInto(degree: Int, s: Double, width: Double, outOffset: Int, tmpOffset: Int) {
    val n = degree + 1
    fill(0.0, outOffset, outOffset + (TWO + 1) * n)
    if (s == 0.0 || s == 1.0) {
        basisAtEnd(degree, s == 1.0, width, outOffset)
        return
    }
    this[tmpOffset] = 1.0
    val oneMinus = 1.0 - s
    for (d in 1..degree) {
        val row = tmpOffset + d * n
        val prev = tmpOffset + (d - 1) * n
        this[row] = oneMinus * this[prev]
        for (i in 1 until d) this[row + i] = oneMinus * this[prev + i] + s * this[prev + i - 1]
        this[row + d] = s * this[prev + d - 1]
    }
    copyInto(this, outOffset, tmpOffset + degree * n, tmpOffset + degree * n + n)
    for (order in 1..min(TWO, degree)) {
        val below = degree - order
        val scale = falling(degree, order) / pow(width, order)
        val outRow = outOffset + order * n
        val belowOff = tmpOffset + below * n
        for (i in 0..degree) {
            this[outRow + i] = scale * differenced(this, belowOff, below + 1, order, i)
        }
    }
}

private fun DoubleArray.basisAtEnd(degree: Int, atEnd: Boolean, width: Double, outOffset: Int) {
    val n = degree + 1
    val end = if (atEnd) degree else 0
    this[outOffset + end] = 1.0
    if (degree >= 1) {
        val scale = degree.toDouble() / width
        val row = outOffset + n
        if (atEnd) {
            this[row + degree - 1] = -scale
            this[row + degree] = scale
        } else {
            this[row] = -scale
            this[row + 1] = scale
        }
    }
    if (degree >= TWO) {
        val scale = degree.toDouble() * (degree - 1) / (width * width)
        val row = outOffset + TWO * n
        val base = if (atEnd) degree - TWO else 0
        this[row + base] = scale
        this[row + base + 1] = -TWO * scale
        this[row + base + TWO] = scale
    }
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
    val net = clamped.net
    val weights = clamped.weights
    val nu = net.size
    val nv = net.first().size
    val nU = degreeU + 1
    val nV = degreeV + 1
    val planU = knotPlan(degreeU, clamped.knotsU)
    val planV = knotPlan(degreeV, clamped.knotsV)
    val uSegments = DoubleArray(planU.steps * nU * nv * HOMOGENEOUS)
    val colPoints = DoubleArray(nu * HOMOGENEOUS)
    val bufU = DoubleArray(TWO * nU * HOMOGENEOUS)
    for (j in 0 until nv) {
        for (i in 0 until nu) {
            val pt = net[i][j]
            val w = weights?.get(i)?.get(j) ?: 1.0
            val dst = i * HOMOGENEOUS
            colPoints[dst] = pt.x * w
            colPoints[dst + 1] = pt.y * w
            colPoints[dst + 2] = pt.z * w
            colPoints[dst + AXES] = w
        }
        planU.extractColumnU(colPoints, bufU, uSegments, j, nv)
    }
    val bufV = DoubleArray(TWO * nV * HOMOGENEOUS)
    val spansU = planU.spanFrom.size
    val spansV = planV.spanFrom.size
    val result = ArrayList<SpanPatch>(spansU * spansV)
    val rowOut = Array(spansV) { DoubleArray(0) }
    for (s in 0 until spansU) {
        for (t in 0 until spansV) rowOut[t] = DoubleArray(nU * nV * HOMOGENEOUS)
        for (i in 0..degreeU) {
            planV.extractRowV(uSegments, (s * nU + i) * nv * HOMOGENEOUS, bufV, rowOut, i * nV * HOMOGENEOUS)
        }
        val fromU = planU.spanFrom[s]
        val toU = planU.spanTo[s]
        for (t in 0 until spansV) {
            result.add(SpanPatch(degreeU, degreeV, ParameterSpan(fromU, toU, planV.spanFrom[t], planV.spanTo[t]), rowOut[t]))
        }
    }
    return result
}

/** Precomputed knot-insertion plan for decomposing a clamped B-spline of [degree] into Bézier segments once per direction. */
private class KnotPlan(
    val degree: Int,
    val spanFrom: DoubleArray,
    val spanTo: DoubleArray,
    val multiplicities: IntArray,
    val copyStarts: IntArray,
    val alphas: Array<DoubleArray?>,
) {
    val steps: Int get() = multiplicities.size

    fun extractColumnU(points: DoubleArray, buf: DoubleArray, out: DoubleArray, j: Int, nv: Int) {
        val n = degree + 1
        val spanLen = n * HOMOGENEOUS
        var curOff = 0
        var nextOff = spanLen
        points.copyInto(buf, curOff, 0, spanLen)
        for (step in 0 until steps) {
            val mult = multiplicities[step]
            val copyStart = copyStarts[step]
            raiseFlat(buf, curOff, nextOff, step, copyStart >= 0)
            val segBase = step * n * nv
            for (i in 0 until n) {
                buf.copyInto(out, (segBase + i * nv + j) * HOMOGENEOUS, curOff + i * HOMOGENEOUS, curOff + (i + 1) * HOMOGENEOUS)
            }
            if (copyStart >= 0) {
                val from = maxOf(0, degree - mult)
                points.copyInto(buf, nextOff + from * HOMOGENEOUS, (copyStart + from) * HOMOGENEOUS, (copyStart + n) * HOMOGENEOUS)
                val tmp = curOff
                curOff = nextOff
                nextOff = tmp
            }
        }
    }

    fun extractRowV(points: DoubleArray, pointsOffset: Int, buf: DoubleArray, rowOut: Array<DoubleArray>, dstOffset: Int) {
        val n = degree + 1
        val spanLen = n * HOMOGENEOUS
        var curOff = 0
        var nextOff = spanLen
        points.copyInto(buf, curOff, pointsOffset, pointsOffset + spanLen)
        for (step in 0 until steps) {
            val mult = multiplicities[step]
            val copyStart = copyStarts[step]
            raiseFlat(buf, curOff, nextOff, step, copyStart >= 0)
            if (step < rowOut.size) buf.copyInto(rowOut[step], dstOffset, curOff, curOff + spanLen)
            if (copyStart >= 0) {
                val from = maxOf(0, degree - mult)
                points.copyInto(
                    buf,
                    nextOff + from * HOMOGENEOUS,
                    pointsOffset + (copyStart + from) * HOMOGENEOUS,
                    pointsOffset + (copyStart + n) * HOMOGENEOUS,
                )
                val tmp = curOff
                curOff = nextOff
                nextOff = tmp
            }
        }
    }

    private fun raiseFlat(buf: DoubleArray, curOff: Int, nextOff: Int, step: Int, saveNext: Boolean) {
        val alphaRow = alphas[step] ?: return
        val mult = multiplicities[step]
        val rounds = degree - mult
        val lastBase = curOff + degree * HOMOGENEOUS
        for (j in 1..rounds) {
            val s = mult + j
            for (k in degree downTo s) {
                val alpha = alphaRow[k - s]
                val oneMinus = 1.0 - alpha
                val cur = curOff + k * HOMOGENEOUS
                val prev = cur - HOMOGENEOUS
                for (c in 0 until HOMOGENEOUS) buf[cur + c] = alpha * buf[cur + c] + oneMinus * buf[prev + c]
            }
            if (saveNext) buf.copyInto(buf, nextOff + (rounds - j) * HOMOGENEOUS, lastBase, lastBase + HOMOGENEOUS)
        }
    }
}

private fun knotPlan(degree: Int, knots: List<Double>): KnotPlan {
    val endRange = knots.size - degree - 1
    var spanCount = 0
    for (i in degree until endRange) if (knots[i + 1] > knots[i]) spanCount++
    val spanFrom = DoubleArray(spanCount)
    val spanTo = DoubleArray(spanCount)
    var sp = 0
    for (i in degree until endRange) {
        if (knots[i + 1] > knots[i]) {
            spanFrom[sp] = knots[i]
            spanTo[sp] = knots[i + 1]
            sp++
        }
    }
    val m = knots.size - 1
    val mults = ArrayList<Int>(spanCount)
    val copies = ArrayList<Int>(spanCount)
    val alphaList = ArrayList<DoubleArray?>(spanCount)
    var a = degree
    var b = degree + 1
    while (b < m) {
        val start = b
        while (b < m && knots[b + 1] == knots[b]) b++
        val mult = b - start + 1
        mults.add(mult)
        alphaList.add(
            if (mult < degree) {
                val numer = knots[b] - knots[a]
                DoubleArray(degree - mult) { numer / (knots[a + mult + 1 + it] - knots[a]) }
            } else {
                null
            },
        )
        copies.add(if (b < m) b - degree else -1)
        if (b < m) {
            a = b
            b++
        }
    }
    return KnotPlan(
        degree,
        spanFrom,
        spanTo,
        IntArray(mults.size) { mults[it] },
        IntArray(copies.size) { copies[it] },
        alphaList.toTypedArray(),
    )
}

/**
 * The very surface over [part], a box of parameters within its span, as a patch of its own: de Casteljau's steps cut
 * each line of its weighted points at the box's ends. Its bounds are those of that part alone.
 */
internal fun SpanPatch.within(part: ParameterSpan): SpanPatch {
    val out = weighted.copyOf()
    val work = evaluationScratch((max(degreeU, degreeV) + 1) * HOMOGENEOUS)
    cutDirection(
        out,
        work,
        alongU = true,
        from = (part.fromU - span.fromU) / (span.toU - span.fromU),
        to = (part.toU - span.fromU) / (span.toU - span.fromU),
    )
    cutDirection(
        out,
        work,
        alongU = false,
        from = (part.fromV - span.fromV) / (span.toV - span.fromV),
        to = (part.toV - span.fromV) / (span.toV - span.fromV),
    )
    return SpanPatch(degreeU, degreeV, part, out)
}

private fun SpanPatch.cutDirection(out: DoubleArray, work: DoubleArray, alongU: Boolean, from: Double, to: Double) {
    val across = degreeV + 1
    val degree = if (alongU) degreeU else degreeV
    val lines = if (alongU) across else degreeU + 1
    val step = if (alongU) across * HOMOGENEOUS else HOMOGENEOUS
    val lineStep = if (alongU) HOMOGENEOUS else across * HOMOGENEOUS
    for (line in 0 until lines) {
        val base = line * lineStep
        for (k in 0..degree) out.copyInto(work, k * HOMOGENEOUS, base + k * step, base + k * step + HOMOGENEOUS)
        // The part before [to], then of that the part after [from], its share of it.
        cutLineInPlace(work, degree, to, keepFirst = true)
        if (to > 0.0) cutLineInPlace(work, degree, from / to, keepFirst = false)
        for (k in 0..degree) work.copyInto(out, base + k * step, k * HOMOGENEOUS, (k + 1) * HOMOGENEOUS)
    }
}

/**
 * de Casteljau's steps at [t] over [degree] + 1 weighted points in [work], written back in place as the points of the
 * line before [t] ([keepFirst]) or after it.
 */
private fun cutLineInPlace(work: DoubleArray, degree: Int, t: Double, keepFirst: Boolean) {
    if (keepFirst) cutLineFirst(work, degree, t) else cutLineRest(work, degree, t)
}

private fun cutLineFirst(work: DoubleArray, degree: Int, t: Double) {
    val oneMinus = 1.0 - t
    for (r in 1..degree) {
        for (k in degree downTo r) {
            val cur = k * HOMOGENEOUS
            val prev = cur - HOMOGENEOUS
            for (c in 0 until HOMOGENEOUS) work[cur + c] = oneMinus * work[prev + c] + t * work[cur + c]
        }
    }
}

private fun cutLineRest(work: DoubleArray, degree: Int, t: Double) {
    val oneMinus = 1.0 - t
    for (r in 1..degree) {
        val end = (degree - r + 1) * HOMOGENEOUS
        var at = 0
        while (at < end) {
            work[at] = oneMinus * work[at] + t * work[at + HOMOGENEOUS]
            at++
        }
    }
}

/** de Casteljau's steps at [t] over [degree] + 1 weighted points in [work] from [offset], leaving the weighted point at [offset]. */
private fun casteljauInPlace(work: DoubleArray, offset: Int, degree: Int, t: Double) {
    val oneMinus = 1.0 - t
    for (r in 1..degree) {
        val end = offset + (degree - r + 1) * HOMOGENEOUS
        var at = offset
        while (at < end) {
            work[at] = oneMinus * work[at] + t * work[at + HOMOGENEOUS]
            at++
        }
    }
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
    val allSpans = spans
    val open = PatchHeap(allSpans.size, axis, within, highestSample(allSpans[0], axis))
    for (i in 1 until allSpans.size) open.updateBest(allSpans[i])
    for (i in allSpans.indices) open.enqueueIfHigher(allSpans[i])
    val domainU = spanU.endInclusive - spanU.start
    val domainV = spanV.endInclusive - spanV.start
    while (open.size > 0 && open.topReach() - open.bestAlong > within) {
        stillWanted()
        val patch = open.pop()
        val (alongU, alongV) = patch.netLengths()
        val span = patch.span
        // Halved no further than its parameters part: a span a parameter's last digit wide holds one point.
        val longer = alongU >= alongV
        val width = if (longer) span.toU - span.fromU else span.toV - span.fromV
        val scale = if (longer) maxOf(abs(span.fromU), abs(span.toU), domainU) else maxOf(abs(span.fromV), abs(span.toV), domainV)
        if (width <= scale.ulp * 2) continue
        val (firstHalf, secondHalf) = patch.halved(longer)
        open.consider(firstHalf)
        open.consider(secondHalf)
    }
    return open.best
}

private fun SpanPatch.maxReachAlong(axis: Vec3): Double {
    var most = Double.NEGATIVE_INFINITY
    val ax = axis.x
    val ay = axis.y
    val az = axis.z
    var at = 0
    while (at < weighted.size) {
        val along = (weighted[at] * ax + weighted[at + 1] * ay + weighted[at + 2] * az) / weighted[at + AXES]
        if (along > most) most = along
        at += HOMOGENEOUS
    }
    return most
}

private fun highestSample(patch: SpanPatch, axis: Vec3): Vec3 {
    val across = patch.degreeV + 1
    val w = patch.weighted
    val ax = axis.x
    val ay = axis.y
    val az = axis.z
    var bestIdx = 0
    var bestAlong = (w[0] * ax + w[1] * ay + w[2] * az) / w[AXES]
    val c1 = patch.degreeV * HOMOGENEOUS
    val c2 = patch.degreeU * across * HOMOGENEOUS
    val c3 = (patch.degreeU * across + patch.degreeV) * HOMOGENEOUS
    val d1 = (w[c1] * ax + w[c1 + 1] * ay + w[c1 + 2] * az) / w[c1 + AXES]
    if (d1 > bestAlong) {
        bestAlong = d1
        bestIdx = c1
    }
    val d2 = (w[c2] * ax + w[c2 + 1] * ay + w[c2 + 2] * az) / w[c2 + AXES]
    if (d2 > bestAlong) {
        bestAlong = d2
        bestIdx = c2
    }
    val d3 = (w[c3] * ax + w[c3 + 1] * ay + w[c3 + 2] * az) / w[c3 + AXES]
    if (d3 > bestAlong) {
        bestAlong = d3
        bestIdx = c3
    }
    val mid = patch.point(patch.span.middleU, patch.span.middleV)
    if ((mid dot axis) > bestAlong) return mid
    val bw = w[bestIdx + AXES]
    return Vec3(w[bestIdx] / bw, w[bestIdx + 1] / bw, w[bestIdx + 2] / bw)
}

/** Binary max-heap of patches ordered by reach along [axis], giving O(log k) push and pop. */
private class PatchHeap(initialCapacity: Int, private val axis: Vec3, private val within: Double, initialBest: Vec3) {
    private var patches = arrayOfNulls<SpanPatch>(max(initialCapacity, 1))
    private var reaches = DoubleArray(max(initialCapacity, 1))
    var size = 0
        private set
    var best = initialBest
        private set
    var bestAlong = initialBest dot axis
        private set

    fun topReach(): Double = reaches[0]

    fun updateBest(patch: SpanPatch) {
        val candidate = highestSample(patch, axis)
        val along = candidate dot axis
        if (along > bestAlong) {
            best = candidate
            bestAlong = along
        }
    }

    fun enqueueIfHigher(patch: SpanPatch) {
        val reach = patch.maxReachAlong(axis)
        if (reach > bestAlong + within) push(patch, reach)
    }

    fun consider(patch: SpanPatch) {
        updateBest(patch)
        enqueueIfHigher(patch)
    }

    private fun push(patch: SpanPatch, reach: Double) {
        if (size == reaches.size) {
            patches = patches.copyOf(size * TWO)
            reaches = reaches.copyOf(size * TWO)
        }
        var idx = size++
        while (idx > 0) {
            val parent = (idx - 1) ushr 1
            if (reaches[parent] >= reach) break
            patches[idx] = patches[parent]
            reaches[idx] = reaches[parent]
            idx = parent
        }
        patches[idx] = patch
        reaches[idx] = reach
    }

    fun pop(): SpanPatch {
        val top = checkNotNull(patches[0])
        val last = --size
        val lastPatch = patches[last]
        val lastReach = reaches[last]
        patches[last] = null
        if (last == 0 || lastPatch == null) return top
        siftDown(last, lastPatch, lastReach)
        return top
    }

    private fun siftDown(last: Int, movedPatch: SpanPatch, movedReach: Double) {
        var idx = 0
        val half = last ushr 1
        while (idx < half) {
            var child = (idx shl 1) + 1
            val right = child + 1
            if (right < last && reaches[right] > reaches[child]) child = right
            if (movedReach >= reaches[child]) break
            patches[idx] = patches[child]
            reaches[idx] = reaches[child]
            idx = child
        }
        patches[idx] = movedPatch
        reaches[idx] = movedReach
    }
}
