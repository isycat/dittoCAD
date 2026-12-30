package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.sqrt

/*
 * Past its border a B-spline surface is its slope carried on ([beyond]): each border point's tangent plane, out along
 * the way in it square to the border. Along a border of a span of a polynomial (not rational) spline that is
 * X(σ, t) = S(t) + σ m(t), S the border's points and m = S_a |S_t|² − S_t (S_a · S_t), S_a the derivative across the
 * border and S_t along it: the part of S_a square to the border, a polynomial of three times the border's degree less
 * two. Each strip is a Bézier patch, linear across and of m's degree along, the very surface past the border, so the
 * quadric's implicit value over it is a polynomial as over the spline's own spans ([CrossingPiece]). Beyond a corner,
 * where both ways run out, it is the corner's tangent plane, spanned by the two borders' outward ways there.
 */

/** A side of a spline's parameters: across u ([acrossU]) or v, at the [high] end of the span or the low. */
internal data class BorderSide(val acrossU: Boolean, val high: Boolean)

/**
 * The strips past [sides] of [spline] as far as [out] carries each, every part of each at least that far past the
 * border in space, the spans [patches] reach those sides by, and the blocks past the corners two of the sides meet at;
 * with the parameter line each side's strips end at, beyond. Null where a span's outward way is not proven to keep from
 * nought, as where the surface pinches to a point there.
 */
internal fun slopeStrips(spline: BSplineSurface, patches: List<SpanPatch>, sides: List<BorderSide>, out: Double): SlopeStrips? {
    val onSide = sides.associateWith { side -> patches.filter { side.holds(it.span, spline) } }
    val allRims = cachedRims(spline, onSide)
    val rims = onSide.mapValues { (side, spans) -> spans.map { allRims.getValue(it.span to side) } }
    // How far in parameters each side's strips reach: as far as carries its slowest point the distance asked.
    val widths = rims.filterValues { it.isNotEmpty() }.mapValues { (_, all) ->
        val slowest = all.minOf { it.leastSpeedSquared }
        if (slowest <= 0.0) return null
        out / sqrt(slowest)
    }
    val strips = rims.flatMap { (side, all) -> all.map { it.strip(side, widths.getValue(side)) } }
    val corners = rims.entries.filter { it.key in widths }.flatMap { (side, all) ->
        rims.entries.filter {
            it.key in widths
        }.filter { (other, _) -> other.acrossU != side.acrossU && side.acrossU }.flatMap { (other, others) ->
            all.mapNotNull { rim ->
                others.firstNotNullOfOrNull { rim.cornerWith(it, side, other, widths.getValue(side), widths.getValue(other)) }
            }
        }
    }
    val ends = widths.map { (side, width) -> side to side.end(spline) + if (side.high) width else -width }.toMap()
    return SlopeStrips(strips + corners, ends)
}

private fun cachedRims(spline: BSplineSurface, onSide: Map<BorderSide, List<SpanPatch>>): Map<Pair<ParameterSpan, BorderSide>, SlopeRim> {
    val kept = spline.shapeRead.slopeRims.orEmpty()
    val missing = onSide.flatMap { (side, spans) ->
        spans.mapNotNull { patch -> (patch.span to side).takeIf { it !in kept }?.let { it to patch } }
    }
    if (missing.isEmpty()) return kept
    return (kept + missing.associate { (key, patch) -> key to SlopeRim.of(patch, key.second) }).also {
        spline.shapeRead.slopeRims = it
    }
}

/** The patches past a spline's border ([slopeStrips]), and the parameter line each side's end at. */
internal class SlopeStrips(val patches: List<SpanPatch>, private val ends: Map<BorderSide, Double>) {
    /** Whether a point at parameters [u], [v] lies on the far end of a strip, within [same] of it. */
    fun atFarEnd(u: Double, v: Double, same: Double): Boolean =
        ends.any { (side, at) -> kotlin.math.abs((if (side.acrossU) u else v) - at) <= same }
}

/** Where the side lies in parameters: the span's end or start along the way it is across. */
private fun BorderSide.end(spline: BSplineSurface): Double = when {
    acrossU && high -> spline.spanU.endInclusive
    acrossU -> spline.spanU.start
    high -> spline.spanV.endInclusive
    else -> spline.spanV.start
}

private fun BorderSide.holds(span: ParameterSpan, spline: BSplineSurface): Boolean = end(spline) == when {
    acrossU && high -> span.toU
    acrossU -> span.fromU
    high -> span.toV
    else -> span.fromV
}

/**
 * A span's border on one side: its points S and outward way m ([slopeStrips]) as Bernstein coefficients along the
 * border, each three numbers, m's degree; and how slowly m may run at least, squared.
 */
internal class SlopeRim(val span: ParameterSpan, val points: List<Vec3>, val outward: List<Vec3>) {
    val leastSpeedSquared: Double = leastOf(product(outward, outward), 0.0, 1.0)

    /** The strip past this rim, [width] out in its own parameter, ordered as the surface's parameters run. */
    fun strip(side: BorderSide, width: Double): SpanPatch {
        val far = points.indices.map { k -> points[k] + outward[k] * width }
        val (low, high) = if (side.high) points to far else far to points
        val degree = points.size - 1
        val from = side.end(span)
        val across = if (side.high) from to from + width else from - width to from
        return if (side.acrossU) {
            polynomialPatch(1, degree, ParameterSpan(across.first, across.second, span.fromV, span.toV)) { i, j ->
                (
                    if (i ==
                        0
                    ) {
                        low
                    } else {
                        high
                    }
                    )[j]
            }
        } else {
            polynomialPatch(degree, 1, ParameterSpan(span.fromU, span.toU, across.first, across.second)) { i, j ->
                (
                    if (j ==
                        0
                    ) {
                        low
                    } else {
                        high
                    }
                    )[i]
            }
        }
    }

    /**
     * The block past the corner this rim, across u, and [other], across v, meet at, where they do: the corner's tangent
     * plane between the two outward ways.
     */
    fun cornerWith(other: SlopeRim, side: BorderSide, otherSide: BorderSide, width: Double, otherWidth: Double): SpanPatch? {
        val alongV = if (otherSide.high) span.toV else span.fromV
        val alongU = if (side.high) other.span.toU else other.span.fromU
        if (alongV != (if (otherSide.high) other.span.toV else other.span.fromV) || side.end(span) != alongU) return null
        val k = if (otherSide.high) points.lastIndex else 0
        val l = if (side.high) other.points.lastIndex else 0
        val corner = points[k]
        val (wayU, wayV) = outward[k] to other.outward[l]
        val u = if (side.high) alongU to alongU + width else alongU - width to alongU
        val v = if (otherSide.high) alongV to alongV + otherWidth else alongV - otherWidth to alongV
        return polynomialPatch(1, 1, ParameterSpan(u.first, u.second, v.first, v.second)) { i, j ->
            val outU = if ((i == 1) == side.high) width else 0.0
            val outV = if ((j == 1) == otherSide.high) otherWidth else 0.0
            corner + wayU * outU + wayV * outV
        }
    }

    private fun BorderSide.end(span: ParameterSpan): Double = when {
        acrossU && high -> span.toU
        acrossU -> span.fromU
        high -> span.toV
        else -> span.fromV
    }

    companion object {
        /** The rim of [patch], a polynomial span, on [side]. */
        fun of(patch: SpanPatch, side: BorderSide): SlopeRim {
            val (along, across) = if (side.acrossU) patch.degreeV to patch.degreeU else patch.degreeU to patch.degreeV
            val (wideAlong, wideAcross) = with(patch.span) {
                if (side.acrossU) {
                    (toV - fromV) to (toU - fromU)
                } else {
                    (toU - fromU) to
                        (toV - fromV)
                }
            }
            val line = if (side.high) across else 0
            val next = if (side.high) across - 1 else 1
            val point = { a: Int, k: Int -> if (side.acrossU) patch.controlPoint(a, k) else patch.controlPoint(k, a) }
            val border = List(along + 1) { point(line, it) }
            // The derivative across, in the spline's own parameter, the way that parameter grows.
            val acrossRate = List(along + 1) { k ->
                (point(line, k) - point(next, k)) * (across / wideAcross * if (side.high) 1.0 else -1.0)
            }
            val alongRate = List(along) { k -> (border[k + 1] - border[k]) * (along / wideAlong) }
            val alongSquared = product(alongRate, alongRate)
            val crossing = product(acrossRate, alongRate)
            // m = S_a |S_t|² − S_t (S_a · S_t), outward: at the low end the derivative across points in, so it is turned.
            val sign = if (side.high) 1.0 else -1.0
            val first = timesEach(acrossRate, alongSquared)
            val second = timesEach(alongRate, crossing)
            val outward = first.indices.map { k -> (first[k] - second[k]) * sign }
            return SlopeRim(patch.span, elevated(border, outward.size - 1), outward)
        }
    }
}

/**
 * The least a polynomial over [from] to [to] of the outward way's parameter may come to, proven, by its Bernstein
 * coefficients [c] there: the least of them where all lie above nought, else the least of its two halves', de
 * Casteljau's, halved on until they do or the stretch can be halved no further. A rim whose outward way runs slowly
 * somewhere had coefficients below nought though it never stops, and its strips were not made: the curve past the
 * border was then followed by bends of the spline's pieces, thousands made a meeting (cup's cone face moved out).
 */
private fun leastOf(c: DoubleArray, from: Double, to: Double): Double {
    val least = c.min()
    val middle = (from + to) / 2
    // All above nought, or an end at or below it, where the polynomial is its end coefficient: told either way.
    val told = least > 0.0 || minOf(c.first(), c.last()) <= 0.0
    if (told || middle <= from || middle >= to) return least
    // De Casteljau's steps at the middle: the low half's coefficients are each step's first, the high half's its last.
    val work = c.copyOf()
    val low = DoubleArray(c.size)
    val high = DoubleArray(c.size)
    for (step in c.indices) {
        low[step] = work[0]
        high[c.size - 1 - step] = work[c.size - 1 - step]
        for (k in 0 until c.size - 1 - step) work[k] = (work[k] + work[k + 1]) / 2
    }
    return minOf(leastOf(low, from, middle), leastOf(high, middle, to))
}

/** The Bernstein coefficients of the dot product of two vectors of polynomials, by Bernstein's rule for products. */
private fun product(a: List<Vec3>, b: List<Vec3>): DoubleArray {
    val n = a.size - 1
    val m = b.size - 1
    val out = DoubleArray(n + m + 1)
    for (i in 0..n) {
        val bi = binomial(n, i)
        val ai = a[i]
        for (j in 0..m) {
            val share = bi * binomial(m, j) / binomial(n + m, i + j)
            out[i + j] += share * (ai dot b[j])
        }
    }
    return out
}

/** Each of a vector of polynomials [a] times the polynomial [b], by Bernstein's rule. */
private fun timesEach(a: List<Vec3>, b: DoubleArray): List<Vec3> {
    val n = a.size - 1
    val m = b.size - 1
    val size = n + m + 1
    val ox = DoubleArray(size)
    val oy = DoubleArray(size)
    val oz = DoubleArray(size)
    for (i in 0..n) {
        val bi = binomial(n, i)
        val ai = a[i]
        for (j in 0..m) {
            val scale = bi * binomial(m, j) / binomial(n + m, i + j) * b[j]
            val idx = i + j
            ox[idx] += ai.x * scale
            oy[idx] += ai.y * scale
            oz[idx] += ai.z * scale
        }
    }
    return List(size) { Vec3(ox[it], oy[it], oz[it]) }
}

/** [a] raised to [degree]: the same polynomials, times one of the degree it lacks. */
private fun elevated(a: List<Vec3>, degree: Int): List<Vec3> = timesEach(a, DoubleArray(degree - a.size + 2) { 1.0 })

private fun binomial(n: Int, k: Int): Double {
    var c = 1.0
    for (i in 1..k) c = c * (n - k + i) / i
    return c
}
