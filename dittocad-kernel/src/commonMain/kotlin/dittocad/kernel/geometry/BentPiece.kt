package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.ulp

/*
 * Proven bounds on how sharply a B-spline surface bends, piece by piece of its knot spans' Bézier patches ([SpanPatch]):
 * the principal curvatures of a piece are at most what its tangent plane's turning and its least stretch allow, both
 * bounded from the patch's derivatives over it. See docs/design/proven-span-bounds.md.
 */

/**
 * How the pieces of a surface's spans are made: [precision] apart two points are one ([BSplineSurface.edgeFit]), and a
 * bend of [flat] turns the whole surface under a radian.
 */
internal class Piecing(val precision: Double, val flat: Double) {
    /** The root piece of a span's [patch]: its sides that close to points found ([closingSides]). */
    fun root(patch: SpanPatch): Piece = open(patch, patch.closingSides())

    /** A piece of [patch], whose sides [closings] close to points. */
    fun open(patch: SpanPatch, closings: List<ClosingSide>): Piece = when (closings.size) {
        0 -> Piece(this, patch, null, 0.0, closings)
        1 -> closings.single().let { side ->
            val canonical = if (side.acrossU) patch.transposed() else patch
            Piece(
                this,
                canonical,
                canonical.factored(side.atEnd, side.point),
                if (side.atEnd) canonical.span.toV else canonical.span.fromV,
                closings,
            )
        }
        else -> Piece(this, patch, null, 0.0, closings)
    }
}

/**
 * The pieces' bends as read of the surface offset by [distance] along its normal, nothing for the surface itself: each
 * principal curvature κ, signed along the normal, made κ / (1 − d κ) ([Curvatures.offset]), without bound where d κ may
 * come to one; and a piece settled where that is near what is found on it, as offset, which [piecing] says how near.
 */
internal class Offset(private val piecing: Piecing, val distance: Double) {
    /** How far the offset lies off the surface, either side. */
    val reach = abs(distance)

    /** The bound on the offset's bend over [piece]. */
    fun bend(piece: Piece): Double = if (distance == 0.0) piece.found else piece.curvatures?.offset(distance) ?: Double.POSITIVE_INFINITY

    /**
     * Whether [piece] is settled: halved no further, or near enough what is found on it, as offset: no more than
     * [LOOSEST] times the sharpest found, and what is found no further apart across it than that leaves room for, so
     * that a point's bound is near its own bend even beside a point a side closes to, where the bend rises as one over
     * the distance squared and a piece as wide as its distance off the point bent four times as sharply at its near end
     * as at its far one. An offset that reaches a centre of its curvature between the points found, or bends within the
     * precision at all of them, is settled too: its bound then says how it bends as nearly as any halving would.
     */
    fun settled(piece: Piece): Boolean = piece.fixed || piece.settled(distance, work)

    /** [worked], made once: a lambda made at each piece asked about was about 1.8 GB in 40 s of the RC buggy's collision search. */
    private val work: (Piece) -> Boolean = ::worked

    private fun worked(piece: Piece): Boolean {
        val seen = piece.seen ?: return false
        var (least, most) = Double.POSITIVE_INFINITY to 0.0
        for (k in 0 until seen.size / 2) {
            val sharper = max(abs(offsetBy(distance, seen[2 * k])), abs(offsetBy(distance, seen[2 * k + 1])))
            least = min(least, sharper)
            most = max(most, sharper)
        }
        // Bent within the precision at every point seen, the offset there is within it of one point or curve: halved
        // finer, it is told no nearer. The surface itself is halved on about a point it closes to, where a cut is traced.
        if (distance != 0.0 && (least * piecing.precision >= 1.0 || reachesCentre(seen))) return true
        return bend(piece) <= LOOSEST * most + piecing.flat && most - least <= (LOOSEST - 1.0) * most + piecing.flat
    }
}

/**
 * Whether the curvatures [seen] at points of a piece, each point's two side by side, have one of them on both sides of
 * one over the distance: the offset then reaches that curvature's centre between the points, and bends without bound
 * there, as its bound says, however finely it is halved. An offset of a 3 mm round by 2.9998 mm was halved on about its
 * centres until memory gave out (cup, 2.4 million pieces in one face move).
 */
private fun Offset.reachesCentre(seen: DoubleArray): Boolean = (0..1).any { side ->
    var (under, over) = false to false
    for (k in 0 until seen.size / 2) {
        val left = 1.0 - distance * seen[2 * k + side]
        under = under || left <= 0.0
        over = over || left >= 0.0
    }
    under && over
}

/** A principal curvature κ, signed along the normal, as on a surface offset by [distance] along it: κ / (1 − d κ), without bound where d κ comes to one. */
private fun offsetBy(distance: Double, bend: Double): Double =
    (1.0 - distance * bend).let { if (it != 0.0) bend / it else Double.POSITIVE_INFINITY }

/**
 * A piece of a span's patch, [patch], with a proven bound on the principal curvatures of its points, [found], all of
 * them within [box]: infinite where none holds. Where its side at v = [pole] closes to a point, S less that point is
 * (v − [pole]) [rest] ([SpanPatch.factored]), the bend bounded from what is left, whose stretch the factor does not take
 * to nothing; where more than one of its sides close, [closings], it has no bound and is halved across them.
 *
 * A piece is settled where its bound is near what is found on it ([Offset.settled]), where it can be halved no further,
 * or where no bound holds and it is no wider than two points are apart: a fold's, or along a side that closes to a
 * point ([fixed]); the surface and its offsets read the same pieces. Its halves are made only when a search asks of it more than its own bound answers: a bound asked of a large
 * surface reads the few pieces about where it is asked, and a step whose bend its own bound already fits halves none.
 */
internal class Piece(
    private val piecing: Piecing,
    private val patch: SpanPatch,
    private val rest: SpanPatch?,
    private val pole: Double,
    private val closings: List<ClosingSide>,
    known: DoubleArray? = null,
) {
    /** Bounds on its points' principal curvatures, signed along the surface's normal: none where none holds. */
    val curvatures: Curvatures?

    /** The bound on its points' principal curvatures in size, infinite where none holds. */
    val found: Double

    /** The two principal curvatures at its middle and each corner, signed along the surface's normal: what is found on it. */
    val seen: DoubleArray?

    /** Whether it is halved no further, offset or not: it can be no further, or no bound holds and it is no wider than two points are apart. */
    val fixed: Boolean
    val box: Aabb

    /** How wide [box] is: its diagonal. */
    val size: Double

    init {
        TracingWork.pieces++
        // Worked on copies, so that what is worked of the patch is not kept with the piece.
        val (own, left) = patch.fresh() to rest?.fresh()
        val touches = left != null && (own.span.fromV == pole || own.span.toV == pole)
        // A piece of a patch turned u for v, about a side across u that closes, has the other normal.
        val turned = closings.size == 1 && closings.single().acrossU
        val plain = if (closings.size > 1 || touches) null else plainBend(own)
        val factored = if (left == null || touches) null else factoredBend(own, left, pole)
        val both = if (plain != null && factored != null) plain.within(factored) else plain ?: factored
        curvatures = if (turned) both?.flipped() else both
        found = curvatures?.most ?: Double.POSITIVE_INFINITY
        seen = if (curvatures == null) null else seen(own, turned, known)
        // Beside a side that closes to a point the bend is bounded up to the point: a piece of a span that closes is halved
        // towards the point as far as a search reaches, and is not settled at the precision with no bound, as a point 3
        // microns off it was, with none within 0.01 mm.
        fixed = spent(own) || (found.isInfinite() && left == null && width(own) <= piecing.precision)
        // The patch lies within its net's hull and within its reach of its middle: within both boxes, the tighter where they cross.
        val hull = own.hull()
        val reach = own.quotientBounds().let { b -> Aabb(b.middle, b.middle).grown(b.of(0, 0)) }
        box = Aabb(
            Vec3(max(hull.min.x, reach.min.x), max(hull.min.y, reach.min.y), max(hull.min.z, reach.min.z)),
            Vec3(min(hull.max.x, reach.max.x), min(hull.max.y, reach.max.y), min(hull.max.z, reach.max.z)),
        )
        size = (box.max - box.min).length
    }

    @kotlin.concurrent.Volatile
    private var halves: Array<Piece>? = null

    @kotlin.concurrent.Volatile
    private var lastSettled: Settled? = null

    /** Whether it is settled read offset by [distance], as [work] says: kept for the last distance asked, which a search asks again of each piece it passes. */
    fun settled(distance: Double, work: (Piece) -> Boolean): Boolean =
        lastSettled?.takeIf { it.distance == distance }?.answer ?: work(this).also { lastSettled = Settled(distance, it) }

    /** Its two halves, made the first time they are asked for: by whichever thread asks first, each the same. */
    fun halves(): Array<Piece> = halves ?: made().also { halves = it }

    private fun made(): Array<Piece> {
        if (closings.size > 1) {
            // Halved across the sides that close, each half keeps those it still has.
            val alongU = when {
                closings.all { it.acrossU } -> true
                closings.none { it.acrossU } -> false
                else -> longerAlongU(patch)
            }
            val (low, high) = patch.halved(alongU)
            return arrayOf(
                piecing.open(low, closings.filter { it.acrossU != alongU || !it.atEnd }),
                piecing.open(high, closings.filter { it.acrossU != alongU || it.atEnd }),
            )
        }
        // Towards a side that closes the halving is along v: across it the piece is already no wider than its distance off it.
        val touches = rest != null && (patch.span.fromV == pole || patch.span.toV == pole)
        val alongU = !touches && longerAlongU(patch)
        val (low, high) = patch.halved(alongU)
        val (restLow, restHigh) = rest?.halved(alongU) ?: (null to null)
        return arrayOf(
            Piece(piecing, low, restLow, pole, closings, kept(seen, alongU, false)),
            Piece(piecing, high, restHigh, pole, closings, kept(seen, alongU, true)),
        )
    }
}

/** Whether a piece is settled read offset by [distance]. */
private class Settled(val distance: Double, val answer: Boolean)

/** The points this patch's sides close to ([closingSides]). */
internal fun SpanPatch.closingPoints(): List<Vec3> = closingSides().map { it.point }

/**
 * The sides of this patch that close to a point: each side's points within the model's resolution of one. The patch
 * less that point is then that side's factor times the rest ([SpanPatch.factored]), which holds only where the side's
 * points are the point. A side whose points lie a file's accuracy apart is no point: a groove's spline about an O-ring
 * begins with spans narrower than the file's 0.01 mm, and taken to close, each was factored as though it did and given
 * no bound, and a search beside it halved its cells to a ten-millionth of the region (hex drive O-rings).
 */
private fun SpanPatch.closingSides(): List<ClosingSide> = Tolerance.DEFAULT.linear.let { precision ->
    listOfNotNull(
        closingAlongV(false, precision)?.let { ClosingSide(false, false, it) },
        closingAlongV(true, precision)?.let { ClosingSide(false, true, it) },
        transposed().closingAlongV(false, precision)?.let { ClosingSide(true, false, it) },
        transposed().closingAlongV(true, precision)?.let { ClosingSide(true, true, it) },
    )
}

/** A side of a patch that closes to [point]: where u ([acrossU]) or v is its span's end ([atEnd]) or start. */
internal class ClosingSide(val acrossU: Boolean, val atEnd: Boolean, val point: Vec3)

/** How wide [patch] is: its hull's diagonal. */
private fun width(patch: SpanPatch): Double = patch.hull().let { it.max - it.min }.length

/** Whether [patch] is longer along u than along v: by its net's longest line each way, which each halving that way halves. */
private fun longerAlongU(patch: SpanPatch): Boolean = patch.netLengths().let { (u, v) -> u >= v }

/** Whether [patch]'s span can be halved no further, its middle one of its ends in floating point either way. */
private fun spent(patch: SpanPatch): Boolean = with(patch.span) {
    middleU == fromU || middleU == toU || middleV == fromV || middleV == toV
}

/**
 * The two principal curvatures at [patch]'s middle and each corner, in turn, signed along its normal, or the other one
 * where [turned]: nothing where its derivatives cross to nothing. A corner [known] already, a number there and not NaN,
 * is not worked again.
 */
private fun seen(patch: SpanPatch, turned: Boolean, known: DoubleArray?): DoubleArray = with(patch.span) {
    val sign = if (turned) -1.0 else 1.0
    val points = listOf(middleU to middleV, fromU to fromV, fromU to toV, toU to fromV, toU to toV)
    val out = known?.copyOf() ?: DoubleArray(2 * points.size) { Double.NaN }
    points.forEachIndexed { k, (u, v) ->
        if (k == 0 || out[2 * k].isNaN()) {
            out[2 * k] = 0.0
            out[2 * k + 1] = 0.0
            principal(if (k == 0) patch.numerators.atMiddle else patch.derivatives(u, v))?.let { (low, high) ->
                out[2 * k] = sign * low
                out[2 * k + 1] = sign * high
            }
        }
    }
    out
}

/**
 * What a half along u ([alongU]) or v, the [high] one or the low, keeps of its piece's [seen]: the two corners they
 * share, each at its own place among the half's, NaN for the rest.
 */
private fun kept(seen: DoubleArray?, alongU: Boolean, high: Boolean): DoubleArray? = seen?.let {
    val out = DoubleArray(it.size) { Double.NaN }
    // The corners after the middle, k = 1 + 2 at u's end + 1 at v's end: those at the half's end of the halving's way.
    for (k in 1 until it.size / 2) {
        val atEnd = if (alongU) (k - 1) / 2 == 1 else (k - 1) % 2 == 1
        if (atEnd == high) {
            out[2 * k] = it[2 * k]
            out[2 * k + 1] = it[2 * k + 1]
        }
    }
    out
}

/** The two principal curvatures of a surface whose derivatives are [d], by its two forms: none where its derivatives cross to nothing. */
private fun principal(d: Array<Array<Vec3>>): Pair<Double, Double>? {
    val (su, sv) = d[1][0] to d[0][1]
    val cross = su cross sv
    if (cross.length == 0.0) return null
    val n = cross.normalized()
    val (e, f, g) = Triple(su dot su, su dot sv, sv dot sv)
    val (l, m, nn) = Triple(d[2][0] dot n, d[1][1] dot n, d[0][2] dot n)
    val area = e * g - f * f
    val mean = (e * nn - 2 * f * m + g * l) / (2 * area)
    val gauss = (l * nn - m * m) / area
    val apart = sqrt(max(0.0, mean * mean - gauss))
    return (mean - apart to mean + apart).takeIf { it.first.isFinite() && it.second.isFinite() }
}

/**
 * The bend of a piece where the surface's own derivatives keep their rank: J = [S_u S_v], its second derivatives' share
 * along the normal at the middle, and the most the normal turns over the piece times the second derivatives.
 */
private fun plainBend(patch: SpanPatch): Curvatures? {
    val span = patch.span
    val d = patch.numerators.atMiddle
    val normal = (d[1][0] cross d[0][1]).takeIf { it.length > 0.0 }?.normalized() ?: return null
    val m = patch.quotientBounds()
    val off = patch.quotientBounds(normal)
    val (hu, hv) = half(span)
    val stretch = Stretch(
        d[1][0],
        d[0][1],
        m.of(2, 0) * hu + m.of(1, 1) * hv,
        m.of(1, 1) * hu + m.of(0, 2) * hv,
        m.of(0, 1),
        Rise(off.of(1, 0), off.of(0, 1), m.of(1, 0)),
    )
    val centre = Triple(d[2][0] dot normal, d[1][1] dot normal, d[0][2] dot normal)
    val spread by lazy {
        Triple(
            patch.secondOff(2, normal, centre.first),
            patch.secondOff(1, normal, centre.second),
            patch.secondOff(0, normal, centre.third),
        )
    }
    // Of one weight, the form's change is bounded whole, the normal's turning with it; else each part alone.
    val whole = patch.formSpread()
    // The normal n turning by t changes n · S_ab by (n − n₀) · s_ab and (n − n₀) · (S_ab − s_ab): the first no more than
    // t times s_ab's part across n₀, and its part along n₀ times t² / 2, (n − n₀) · n₀ being −|n − n₀|² / 2.
    val turning = { a: Int, b: Int, along: Double, turn: Double ->
        val s = d[a][b]
        min(m.of(a, b), (s - normal * along).length + abs(along) * turn * HALF + (m.of(a, b) - s.length)) * turn
    }
    return stretch.bend(centre, whole?.first ?: patch.numerators.firstOff()) { turn ->
        whole?.second ?: Triple(
            spread.first + turning(2, 0, centre.first, turn),
            spread.second + turning(1, 1, centre.second, turn),
            spread.third + turning(0, 2, centre.third, turn),
        )
    }
}

/**
 * The bend of a piece of a patch whose side at v₀ = [pole] closes to a point, S − P = (v − v₀) T, T being [rest]: along
 * a direction (a, b), with a' = (v − v₀) a, the surface moves by T_u a' + (T + (v − v₀) T_v) b and its second form is
 * a'² T_uu·n / (v − v₀) + 2 a' b T_uv·n + b² S_vv·n, T_u·n being nothing; so the bend is bounded from J' = [T_u, T +
 * (v − v₀) T_v], which keeps its rank up to the side where the surface is smooth there, and the piece's least distance
 * off the side.
 */
private fun factoredBend(patch: SpanPatch, rest: SpanPatch, pole: Double): Curvatures? {
    val span = rest.span
    val d = rest.numerators.atMiddle
    val own = patch.numerators.atMiddle
    val (nearest, farthest) = abs(span.fromV - pole).let { a -> abs(span.toV - pole).let { b -> min(a, b) to max(a, b) } }
    val away = span.middleV - pole
    val across = d[0][0] + d[0][1] * away
    val normal = (d[1][0] cross across).takeIf { it.length > 0.0 }?.normalized() ?: return null
    val m = rest.quotientBounds()
    val off = rest.quotientBounds(normal)
    val ownBounds = patch.quotientBounds()
    val (hu, hv) = half(span)
    val stretch = Stretch(
        d[1][0],
        across,
        m.of(2, 0) * hu + m.of(1, 1) * hv,
        (m.of(1, 0) + farthest * m.of(1, 1)) * hu + (2 * m.of(0, 1) + farthest * m.of(0, 2)) * hv,
        d[0][0].length + m.of(0, 0) + farthest * m.of(0, 1),
        Rise(off.of(1, 0), abs(d[0][0] dot normal) + off.of(0, 0) + farthest * off.of(0, 1), m.of(1, 0)),
    )
    val tuu = d[2][0] dot normal
    val centre = Triple(tuu / away, d[1][1] dot normal, own[0][2] dot normal)
    // 1 / (v − v₀) differs from its middle's by no more than half the span over the least and the middle's distances.
    val spread = Triple(
        rest.secondOff(2, normal, tuu) / nearest + abs(tuu) * hv / (nearest * abs(away)),
        rest.secondOff(1, normal, centre.second),
        patch.secondOff(0, normal, centre.third),
    )
    // S_u × S_v is (v − v₀) T_u × (T + (v − v₀) T_v): the surface's own normal is this one on the far side of v₀ from its start.
    return stretch.bend(centre) { turn ->
        Triple(spread.first + m.of(2, 0) * turn / nearest, spread.second + m.of(1, 1) * turn, spread.third + ownBounds.of(0, 2) * turn)
    }?.let { if (away > 0.0) it else it.flipped() }
}

/**
 * Bounds on a piece's two principal curvatures, signed along the surface's own normal, S_u × S_v: the lesser between
 * [lowest] and [lowHigh], the greater between [highLow] and [highest]; and the unit [normal] at its middle, which no
 * normal of the piece lies further from than [turn], where it is known.
 */
internal class Curvatures(
    val lowest: Double,
    val lowHigh: Double,
    val highLow: Double,
    val highest: Double,
    val normal: Vec3? = null,
    val turn: Double = 2.0,
) {
    /** The most either comes to in size. */
    val most: Double get() = max(abs(lowest), abs(highest))

    /** Both bounds and [other]'s holding: the tighter of each. */
    fun within(other: Curvatures) = Curvatures(
        max(lowest, other.lowest),
        min(lowHigh, other.lowHigh),
        max(highLow, other.highLow),
        min(highest, other.highest),
        if (turn <= other.turn) normal else other.normal,
        min(turn, other.turn),
    )

    /** The same along the other normal. */
    fun flipped() = Curvatures(-highest, -highLow, -lowHigh, -lowest, normal?.let { it * -1.0 }, turn)

    /**
     * The most either comes to in size on the surface offset by [distance] along that normal, κ / (1 − d κ) rising
     * with κ: at an end of either's bounds, or without bound where d κ may come to one between them.
     */
    fun offset(distance: Double): Double = max(offsetOf(distance, lowest, lowHigh), offsetOf(distance, highLow, highest))
}

/** The most κ / (1 − d κ) comes to in size for κ from [low] to [high], d being [distance]: none where 1 − d κ comes to nothing. */
private fun offsetOf(distance: Double, low: Double, high: Double): Double {
    val (from, to) = 1.0 - distance * low to 1.0 - distance * high
    // Both of one sign, their product positive: 1 − d κ keeps clear of nothing between them, being linear in κ.
    if (!(from * to > 0.0)) return Double.POSITIVE_INFINITY
    return max(abs(low / from), abs(high / to))
}

/** Half a span's width along u and along v: the most a point of it lies from its middle each way. */
private fun half(span: ParameterSpan): Pair<Double, Double> = (span.toU - span.fromU) * HALF to (span.toV - span.fromV) * HALF

/**
 * The most the two columns of a piece's Jacobian rise off its middle's tangent plane anywhere on it, [first] and
 * [second], and the most the first is long, [mostFirst].
 */
private class Rise(val first: Double, val second: Double, val mostFirst: Double)

/**
 * The two columns of a piece's Jacobian at its middle, [first] and [second], the most each differs from that over the
 * piece, [firstOff] and [secondOff], the most the second is anywhere on it, [mostSecond], and how far they [rise].
 */
private class Stretch(
    val first: Vec3,
    val second: Vec3,
    val firstOff: Double,
    val secondOff: Double,
    val mostSecond: Double,
    val rise: Rise,
) {
    /**
     * The bounds on the principal curvatures over the piece, signed along the middle's normal, given [centre], the second
     * form's three numbers at the middle, and [spread], bounds on how far they differ from those anywhere on the piece
     * for a most turn of the normal off its middle's; none where its derivatives cross to nothing. With J at the middle written R's columns' lengths and angle (its
     * metric's Cholesky factor R, so |J w| = |R w|), the first form anywhere on the piece is at least |R w|² (1 − r)²,
     * r the most J differs from its middle's over the least stretch there, and at most |R w|² (1 + r)²; and the second,
     * in y = R w, differs from the middle's by numbers no more than R⁻¹'s sizes carry the bounds to. Its eigenvalues,
     * so far apart, over those bound each principal curvature: as near the true
     * as the bounds are, however unlike the two columns' lengths, where a bound over the least stretch squared alone
     * was as many times looser as their lengths' ratio squared.
     */
    fun bend(
        centre: Triple<Double, Double, Double>,
        metric: Triple<Double, Double, Double>? = null,
        spread: (Double) -> Triple<Double, Double, Double>,
    ): Curvatures? {
        val (e, f, g) = Triple(first dot first, first dot second, second dot second)
        val r11 = sqrt(e)
        val r12 = f / r11
        val r22 = sqrt(max(0.0, g - r12 * r12))
        val cross = (first cross second).length
        if (!(r11 > 0.0 && r22 > 0.0 && cross > 0.0)) return null
        // R⁻¹ = [[a, ±b], [0, c]]: w_u = a y_u ± b y_v, w_v = c y_v; J's change over the piece carries y by no more than off.
        val inverse = Inverse(1.0 / r11, abs(r12 / (r11 * r22)), 1.0 / r22)
        val (a, c) = inverse.a to inverse.c
        val off = hypot(firstOff * a, firstOff * inverse.b + secondOff * c)
        // The first form anywhere, in y, lies between (1 ± off)² and, given [metric], one less and one more than it carried: the tighter.
        val by = metric?.let { inverse.carried(it) } ?: Double.POSITIVE_INFINITY
        val shrunk = if (off < 1.0) (1.0 - off) * (1.0 - off) else 0.0
        val (least, most) = (max(shrunk, 1.0 - by) to min((1.0 + off) * (1.0 + off), 1.0 + by)).takeIf { it.first > 0.0 } ?: return null
        val turned = turn(off, cross)
        val apart = inverse.carried(spread(turned))
        // The middle's second form in y, signed, R⁻¹ = [[a, β], [0, c]]: its two eigenvalues, exact.
        val beta = -r12 / (r11 * r22)
        val (l, mm, n) = centre
        val cuu = a * a * l
        val cuv = a * (beta * l + c * mm)
        val cvv = beta * beta * l + 2 * beta * c * mm + c * c * n
        val (mean, radius) = (cuu + cvv) * HALF to hypot((cuu - cvv) * HALF, cuv)
        // What the form differs from the middle's by, carried by R⁻¹'s sizes ([apart]): its larger eigenvalue bounds the rest (Weyl).
        // Each principal curvature, the form over the first form, lies as far off its eigenvalue as that (Courant–Fischer),
        // over the first form's least where it is positive and its most where it is negative, or the other way.
        val low = { x: Double -> (if (x < 0.0) x / least else x / most) * (if (x < 0.0) ROUNDED else 1.0 / ROUNDED) }
        val high = { x: Double -> (if (x > 0.0) x / least else x / most) * (if (x > 0.0) ROUNDED else 1.0 / ROUNDED) }
        val (lower, upper) = mean - radius to mean + radius
        return Curvatures(
            low(lower - apart),
            high(lower + apart),
            low(upper - apart),
            high(upper + apart),
            (first cross second) / cross,
            turned,
        )
    }

    /**
     * The most the normal turns over the piece, given [off], how far J differs from its middle's carried by R⁻¹, and
     * [cross], the columns' cross's length at the middle: no more than twice the most that cross differs over its
     * length; nor, the cross's part along the middle's normal being at least its length there times (1 − off)² and its
     * part across no more than each column's rise times the other's length, by more than √2 times their ratio, under
     * 90°. Round a point a side closes to the columns turn round it a long way while the normal keeps still.
     */
    private fun turn(off: Double, cross: Double): Double {
        val sideways = if (off <
            1.0
        ) {
            (rise.first * mostSecond + rise.second * rise.mostFirst) / (cross * (1.0 - off) * (1.0 - off))
        } else {
            2.0
        }
        val turned = 2.0 * (firstOff * mostSecond + first.length * secondOff) / cross
        return min(2.0, min(turned, if (sideways < 1.0) SQRT2 * sideways else 2.0))
    }
}

/** R⁻¹ = [[a, ±b], [0, c]] of a piece's metric at its middle, by the sizes [a], [b] and [c] of its numbers. */
private class Inverse(val a: Double, val b: Double, val c: Double) {
    /**
     * The most a form whose three numbers, uu, uv and vv, are no more than [form]'s comes to in y = R w: the larger
     * eigenvalue of the numbers so carried, which bounds the form's (Weyl).
     */
    fun carried(form: Triple<Double, Double, Double>): Double {
        val (uu, uv, vv) = form
        val yuu = a * a * uu
        val yuv = a * (b * uu + c * uv)
        val yvv = b * b * uu + 2 * b * c * uv + c * c * vv
        return (yuu + yvv) * HALF + hypot((yuu - yvv) * HALF, yuv)
    }
}

private const val HALF = 0.5

/**
 * How many times the sharpest bend found on a piece its bound may be before it is halved, as well as a bend that turns
 * the whole surface under a radian: what a step is proven from. Tighter costs more pieces; looser, shorter steps and a
 * bend read over more of the surface than a search's reach, a piece settled being read whole.
 */
private const val LOOSEST = 1.25
private val SQRT2 = sqrt(2.0)

/** How much a bound worked in floating point is taken larger, for the rounding of the sums it was worked from. */
private val ROUNDED = 1.0 + 64 * 1.0.ulp
