package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.ulp

/**
 * A span's patch to the second order as the weighted points' own polynomials, each in Bernstein form and of no higher
 * degree than the patch: N = P − [middle] W, the weighted points less the middle times the weight, and W; and, for each
 * derivative of S to the second order, the polynomial W (∂S − s) is less what lower orders bring, s being that
 * derivative at the middle, [atMiddle]. Each comes from N's and W's derivatives by Leibniz' rule on P = W S, so that
 * no products of polynomials are worked: (W (S_u − s_u)) = N_u − s_u W − W_u (S − middle), and so on.
 */
internal class Numerators(patch: SpanPatch) {
    val middle: Vec3
    val atMiddle: Array<Array<Vec3>>

    /** N, and the first and second orders' polynomials less each derivative's middle times W's: (a, b) at [index]. */
    private val less: Array<BernsteinPatch?>

    /** Where the weight is one throughout, what [less]' polynomials are each less, times the weight: (a, b) at [index]. */
    private val shifts = arrayOfNulls<Vec3>(ORDERS)

    /** The most W's derivatives come to in size, (a, b) at [index]; and W's least. */
    private val weights = DoubleArray(ORDERS)
    val least: Double

    /** Where the weight is one throughout, it, and N's derivatives to the second order: u, v, uu, uv and vv. */
    private val single: Double?
    private val plain: List<BernsteinPatch>?

    init {
        val span = patch.span
        atMiddle = patch.derivatives(span.middleU, span.middleV)
        middle = atMiddle[0][0]
        val du = span.toU - span.fromU
        val dv = span.toV - span.fromV
        val count = patch.weighted.size / HOMOGENEOUS
        val shifted = DoubleArray(count * AXES)
        val mx = middle.x
        val my = middle.y
        val mz = middle.z
        val pw = patch.weighted
        for (k in 0 until count) {
            val src = k * HOMOGENEOUS
            val dst = k * AXES
            val wk = pw[src + AXES]
            shifted[dst] = pw[src] - mx * wk
            shifted[dst + 1] = pw[src + 1] - my * wk
            shifted[dst + 2] = pw[src + 2] - mz * wk
        }
        val n = BernsteinPatch(patch.degreeU, patch.degreeV, AXES, shifted)
        val first = patch.weighted[AXES]
        // One weight throughout, as most surfaces' are, is a polynomial of no degree: its derivatives nothing.
        var sameWeight = true
        for (k in 1 until count) {
            if (pw[k * HOMOGENEOUS + AXES] != first) {
                sameWeight = false
                break
            }
        }
        val w = if (sameWeight) {
            BernsteinPatch(0, 0, 1, doubleArrayOf(first))
        } else {
            BernsteinPatch(patch.degreeU, patch.degreeV, 1, DoubleArray(count) { pw[it * HOMOGENEOUS + AXES] })
        }
        least = w.least()
        single = first.takeIf { w.p == 0 && w.q == 0 }
        check(least > 0.0) { "a span's weights are positive" }
        val nu = n.derivative(true, du)
        val nv = n.derivative(false, dv)
        val wu = w.derivative(true, du)
        val wv = w.derivative(false, dv)
        val wuu = wu.derivative(true, du)
        val wuv = wu.derivative(false, dv)
        val wvv = wv.derivative(false, dv)
        weights[index(1, 0)] = wu.most()
        weights[index(0, 1)] = wv.most()
        weights[index(2, 0)] = wuu.most()
        weights[index(1, 1)] = wuv.most()
        weights[index(0, 2)] = wvv.most()
        // Each second derivative worked once, for the plain form and the polynomials less alike.
        val nuu = nu.derivative(true, du)
        val nuv = nu.derivative(false, dv)
        val nvv = nv.derivative(false, dv)
        plain = single?.let { listOf(nu, nv, nuu, nuv, nvv) }
        less = arrayOfNulls(ORDERS)
        less[index(0, 0)] = n
        if (single != null) {
            // One weight throughout, W's derivatives nothing: each polynomial less is its own less its middle's times the
            // weight, read so as asked ([most]) and never made, 3.6 GB of the RC buggy's collision search.
            less[index(1, 0)] = nu
            less[index(0, 1)] = nv
            less[index(2, 0)] = nuu
            less[index(1, 1)] = nuv
            less[index(0, 2)] = nvv
            shifts[index(1, 0)] = atMiddle[1][0]
            shifts[index(0, 1)] = atMiddle[0][1]
            shifts[index(2, 0)] = atMiddle[2][0]
            shifts[index(1, 1)] = atMiddle[1][1]
            shifts[index(0, 2)] = atMiddle[0][2]
        } else {
            less[index(1, 0)] = nu.less(atMiddle[1][0], w)
            less[index(0, 1)] = nv.less(atMiddle[0][1], w)
            less[index(2, 0)] = nuu.less(atMiddle[2][0], w).less(atMiddle[1][0] * TWO.toDouble(), wu)
            less[index(1, 1)] = nuv.less(atMiddle[1][1], w).less(atMiddle[1][0], wv).less(atMiddle[0][1], wu)
            less[index(0, 2)] = nvv.less(atMiddle[0][2], w).less(atMiddle[0][1] * TWO.toDouble(), wv)
        }
    }

    /**
     * Bounds on how far the first form's three numbers, S_a · S_b, lie from their middle's anywhere on the span: each
     * less s_a · s_b is s_a · (S_b − s_b) + s_b · (S_a − s_a) + (S_a − s_a) · (S_b − s_b), the first two read along s_a
     * and s_b ([off]), so that columns turning round the normal, which leave the form as it is, add nothing to the first
     * order.
     */
    fun firstOff(): Triple<Double, Double, Double> {
        val (su, sv) = atMiddle[1][0] to atMiddle[0][1]
        val (u, v) = index(1, 0) to index(0, 1)
        val lengths = off(null)
        val (eu, ev) = lengths[u] to lengths[v]
        val alongU = off(su.normalized())
        val alongV = off(sv.normalized())
        return Triple(
            (2 * su.length * alongU[u] + eu * eu) * ROUNDED,
            (su.length * alongU[v] + sv.length * alongV[u] + eu * ev) * ROUNDED,
            (2 * sv.length * alongV[v] + ev * ev) * ROUNDED,
        )
    }

    /** [SpanPatch.formSpread]. */
    fun plainForm(): PlainForm? {
        // Named one by one, not taken apart from pairs, which a patch's bend made one of each time it was asked.
        val w = single ?: return null
        val polys = plain!!
        val nu = polys[0]
        val nv = polys[1]
        // Each product's coefficients worked into one array, read and worked over again by the next: one made for all
        // six, as long as the longest, a second derivative's with the cross product's parts, whose degrees are nu's and nv's.
        val crossP = nu.p + nv.p
        val crossQ = nu.q + nv.q
        var scratchSize = 0
        for (i in polys.indices) {
            val poly = polys[i]
            val needed = (poly.p + maxOf(crossP, poly.p) + 1) * (poly.q + maxOf(crossQ, poly.q) + 1)
            if (needed > scratchSize) scratchSize = needed
        }
        val scratch = DoubleArray(scratchSize)
        fun dot(x: BernsteinPatch, y: BernsteinPatch): Int = x.dotInto(y, scratch)

        // How far a polynomial of one part, its first [size] coefficients of the array worked, over W to [power], lies
        // from [middle] anywhere: by its coefficients.
        fun from(size: Int, power: Int, middle: Double): Double {
            var scale = 1.0
            repeat(power) { scale /= w }
            var most = Double.NEGATIVE_INFINITY
            for (k in 0 until size) most = maxOf(most, abs(scratch[k] * scale - middle))
            return most * ROUNDED
        }
        val su = atMiddle[1][0]
        val sv = atMiddle[0][1]
        val first = Triple(from(dot(nu, nu), TWO, su dot su), from(dot(nu, nv), TWO, su dot sv), from(dot(nv, nv), TWO, sv dot sv))
        // S_u × S_v, times W².
        val cross = nu.crossPatch(nv)
        val c0 = su cross sv
        val scaled = c0 * (w * w)
        val size = c0.length
        var off = 0.0
        val cc = cross.c
        var k = 0
        while (k < cc.size) {
            val x = cc[k] - scaled.x
            val y = cc[k + 1] - scaled.y
            val z = cc[k + 2] - scaled.z
            off = maxOf(off, sqrt(x * x + y * y + z * z))
            k += AXES
        }
        off = off / (w * w) * ROUNDED
        if (!(off < size)) return null
        fun spread(second: BernsteinPatch, middle: Vec3): Double {
            val d0 = middle dot c0
            return (from(second.dotInto(cross, scratch), TWO + 1, d0) / (size - off) + abs(d0) * off / (size * (size - off))) * ROUNDED
        }
        return PlainForm(
            first,
            Triple(spread(polys[TWO], atMiddle[2][0]), spread(polys[TWO + 1], atMiddle[1][1]), spread(polys[TWO + TWO], atMiddle[0][2])),
        )
    }

    /**
     * Bounds on how far each derivative of S to the second order lies from its middle's over the span, (a, b) at
     * [index], as lengths or along [along], a unit direction: from each order's polynomial, whose coefficients bound
     * it, and what the lower orders bring, over W's least. Each comes to nothing as the span is halved.
     */
    fun off(along: Vec3?): DoubleArray = (if (along == null) lengths else alongLast?.takeIf { it.first == along }?.second)
        ?: worked(along).also { if (along == null) lengths = it else alongLast = along to it }

    // What [off] gave as lengths and along the last direction asked: a piece reads each a few times.
    private var lengths: DoubleArray? = null
    private var alongLast: Pair<Vec3, DoubleArray>? = null

    private fun most(a: Int, b: Int, along: Vec3?): Double = index(a, b).let { k ->
        shifts[k]?.let { less[k]!!.mostLess(it, single!!, along) } ?: less[k]!!.most(along)
    }

    private fun over(x: Double): Double = x / least * ROUNDED

    private fun worked(along: Vec3?): DoubleArray {
        // Worked by functions of numbers, not lambdas, which boxed each: 0.5 GB of the RC buggy's collision search.
        val out = DoubleArray(ORDERS)
        val reach = over(most(0, 0, along))
        out[index(0, 0)] = reach
        out[index(1, 0)] = over(most(1, 0, along) + weights[index(1, 0)] * reach)
        out[index(0, 1)] = over(most(0, 1, along) + weights[index(0, 1)] * reach)
        val u = out[index(1, 0)]
        val v = out[index(0, 1)]
        out[index(2, 0)] = over(most(2, 0, along) + weights[index(2, 0)] * reach + TWO * weights[index(1, 0)] * u)
        out[index(1, 1)] = over(most(1, 1, along) + weights[index(1, 1)] * reach + weights[index(1, 0)] * v + weights[index(0, 1)] * u)
        out[index(0, 2)] = over(most(0, 2, along) + weights[index(0, 2)] * reach + TWO * weights[index(0, 1)] * v)
        return out
    }
}

/**
 * Where the weight is one throughout, bounds on how far the two forms lie from their middle's anywhere on the span
 * ([PlainForm]): each of the first's numbers is one polynomial, S_a · S_b, and each of the second's S_ab · (S_u × S_v)
 * over |S_u × S_v|, so that what the columns' and the normal's turning and the second derivatives' change bring to
 * them, which mostly cancel on a twisted surface, are bounded together. Null for a rational patch, whose products are
 * of degrees as many times higher.
 */
internal fun SpanPatch.formSpread(): PlainForm? = numerators.plainForm()

/**
 * How far a patch's two forms lie from their middle's anywhere on it, each as its three numbers, uu, uv and vv: the
 * first's, S_a · S_b, [first], and the second's, [second].
 */
internal class PlainForm(val first: Triple<Double, Double, Double>, val second: Triple<Double, Double, Double>)

/** Where the derivative (a, b) of the second order or lower is among [Numerators]' own. */
internal fun index(a: Int, b: Int): Int = (a + b) * (a + b + 1) / 2 + b

/**
 * Proven bounds on the patch's derivatives to the second order over its span, [SpanPatch.Bounds.of] (a, b) for
 * ∂ᵃᵤ∂ᵇᵥ S, the zeroth how far it reaches from its middle: each derivative's middle and how far it lies off that
 * ([Numerators.off]). Unlike [SpanPatch.bounds]' terms, which bound each part of a sum alone, these come to the
 * derivatives themselves as the span is halved, a rational patch's as well. Given [along], a unit direction, of the
 * patch's offset along it.
 */
internal fun SpanPatch.quotientBounds(along: Vec3? = null): SpanPatch.Bounds = numerators.quotientBounds(along)

/** [SpanPatch.quotientBounds] from these polynomials, kept by whoever made them. */
internal fun Numerators.quotientBounds(along: Vec3? = null): SpanPatch.Bounds = let { k ->
    val off = k.off(along)
    val size = { x: Vec3 -> if (along == null) x.length else abs(x dot along) }
    val quotient = Array(TWO + 1) { a ->
        DoubleArray(TWO + 1 - a) { b ->
            (if (a + b == 0) 0.0 else size(k.atMiddle[a][b])) +
                off[index(a, b)]
        }
    }
    SpanPatch.Bounds(k.middle, quotient)
}

/**
 * A bound on how far the patch's second derivative ∂ᵃᵤ∂²⁻ᵃᵥ S along [along] lies from [value] anywhere on its span:
 * how far its middle's does and how far it lies off its middle's ([Numerators.off]). Given the derivative's own value
 * at the middle, it comes to nothing as the span is halved.
 */
internal fun SpanPatch.secondOff(a: Int, along: Vec3, value: Double): Double = numerators.let { k ->
    abs((k.atMiddle[a][TWO - a] dot along) - value) * ROUNDED + k.off(along)[index(a, TWO - a)]
}

private const val HOMOGENEOUS = 4
private const val AXES = 3
private const val TWO = 2

/** How many derivatives there are to the second order: (0, 0), two of the first and three of the second. */
private val ORDERS = index(0, TWO) + 1

/** How much a bound worked in floating point is taken larger, for the rounding of the sums it was worked from. */
private val ROUNDED = 1.0 + 64 * 1.0.ulp
