package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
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

    /** The bend that turns the whole surface under a radian, which no bound need come nearer than. */
    val flat: Double get() = piecing.flat

    // Toward the base, k becomes k / (1 + |d| k) until a principal direction folds.
    fun towardBase(piece: Piece): Double {
        val span = piece.curvatures ?: return Double.POSITIVE_INFINITY
        if (max(distance * span.lowest, distance * span.highest) >= 1.0) return bend(piece)
        val toward = max(0.0, if (distance < 0.0) span.highest else -span.lowest)
        return toward / (1.0 + reach * toward)
    }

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
        val whole = piece.curvatures?.whole?.let { if (distance == 0.0) it.most else it.offset(distance) } ?: Double.POSITIVE_INFINITY
        return whole <= LOOSEST * most + piecing.flat && most - least <= (LOOSEST - 1.0) * most + piecing.flat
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
    patch: SpanPatch,
    rest: SpanPatch?,
    private val pole: Double,
    private val closings: List<ClosingSide>,
    known: DoubleArray? = null,
    private val parent: Piece? = null,
    private val high: Boolean = false,
) {
    /**
     * Its patch and rest, until its halves are made: a half's are then made again from its [parent]'s, the same numbers,
     * where asked, which few are. Kept by every piece, a search's pieces held their patches twice over (2026-12-01).
     */
    @kotlin.concurrent.Volatile
    private var held: Patches? = Patches(patch, rest)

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
        val plain = if (closings.size > 1 || touches) null else plainBend(own) { patches().patch }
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
            Vec3(max(hull.minX, reach.minX), max(hull.minY, reach.minY), max(hull.minZ, reach.minZ)),
            Vec3(min(hull.maxX, reach.maxX), min(hull.maxY, reach.maxY), min(hull.maxZ, reach.maxZ)),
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
    fun halves(): Array<Piece> = halves ?: run {
        stillWanted()
        made()
    }.also {
        halves = it
        if (parent != null) held = null
    }

    /** Its patch and rest: those it holds, or made again from its parent's as they were made. */
    private fun patches(): Patches = held ?: parent!!.let { above ->
        above.halvesOf(above.patches()).let { if (high) it.second else it.first }
    }

    /** Whether it is halved along u: towards a side that closes along v, across it already no wider than its distance off it. */
    private fun alongU(of: Patches): Boolean {
        val touches = of.rest != null && (of.patch.span.fromV == pole || of.patch.span.toV == pole)
        return !touches && longerAlongU(of.patch)
    }

    /** Its halves' patches and rests, low and high, of its own, [of]. */
    private fun halvesOf(of: Patches): Pair<Patches, Patches> {
        val alongU = alongU(of)
        val (low, high) = of.patch.halved(alongU)
        val (restLow, restHigh) = of.rest?.halved(alongU) ?: (null to null)
        return Patches(low, restLow) to Patches(high, restHigh)
    }

    private fun made(): Array<Piece> {
        val own = patches()
        val patch = own.patch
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
        val alongU = alongU(own)
        val (low, high) = halvesOf(own)
        return arrayOf(
            Piece(piecing, low.patch, low.rest, pole, closings, kept(seen, alongU, false), this, false),
            Piece(piecing, high.patch, high.rest, pole, closings, kept(seen, alongU, true), this, true),
        )
    }
}

/** A piece's patch and, where a side of it closes to a point, the rest of it less that point ([Piece]). */
private class Patches(val patch: SpanPatch, val rest: SpanPatch?)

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
    val e = su dot su
    val f = su dot sv
    val g = sv dot sv
    val l = d[2][0] dot n
    val m = d[1][1] dot n
    val nn = d[0][2] dot n
    val area = e * g - f * f
    val mean = (e * nn - 2 * f * m + g * l) / (2 * area)
    val gauss = (l * nn - m * m) / area
    val apart = sqrt(max(0.0, mean * mean - gauss))
    return (mean - apart to mean + apart).takeIf { it.first.isFinite() && it.second.isFinite() }
}

/**
 * The bend of a piece where the surface's own derivatives keep their rank: J = [S_u S_v], its second derivatives' share
 * along the normal at the middle, and the most the normal turns over the piece times the second derivatives; [kept],
 * reading the piece's own patch, the same numbers as [patch] with nothing worked out of them.
 */
private fun plainBend(patch: SpanPatch, kept: () -> SpanPatch): Curvatures? {
    val span = patch.span
    val d = patch.numerators.atMiddle
    val normal = (d[1][0] cross d[0][1]).takeIf { it.length > 0.0 }?.normalized() ?: return null
    val m = patch.quotientBounds()
    val off = patch.quotientBounds(normal)
    val (hu, hv) = half(span)
    // Asked of few pieces, if ever: read then on a copy of the piece's own patch, [kept], so that the piece keeps its
    // numbers alone and no copy of them. Keeping this patch, with all its derivatives worked out, held the RC buggy's
    // collision search at 2.7 GB live, its curvature pieces over a gigabyte of it (2026-12-01).
    val across = d[1][0].normalized()
    val stretch = Stretch(
        d[1][0],
        d[0][1],
        m.of(2, 0) * hu + m.of(1, 1) * hv,
        m.of(1, 1) * hu + m.of(0, 2) * hv,
        m.of(0, 1),
        Rise(off.of(1, 0), off.of(0, 1), m.of(1, 0)),
    ) {
        // The second derivatives' parts within the middle's tangent plane, by their parts along two ways across it.
        val bare = kept().fresh()
        val within = listOf(across, normal cross across).map { bare.quotientBounds(it) }
        val most = { a: Int, b: Int -> hypot(within[0].of(a, b), within[1].of(a, b)) }
        most(2, 0) * hu + most(1, 1) * hv to most(1, 1) * hu + most(0, 2) * hv
    }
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
 * normal of the piece lies further from than [turn], where it is known. [whole] are bounds from the change's whole size
 * alone, never tighter than these: a piece is settled on them ([Offset.settled]), so that a bound tightened within a
 * piece never stops its halving sooner and so leaves a coarser piece's bound standing where a finer one's was nearer.
 */
internal class Curvatures(
    val lowest: Double,
    val lowHigh: Double,
    val highLow: Double,
    val highest: Double,
    val normal: Vec3? = null,
    val turn: Double = 2.0,
    val along: Along? = null,
    private val wholeBounds: DoubleArray? = null,
) {
    /** The bounds from the change's whole size alone: these, where no tighter ones were found. */
    val whole: Curvatures
        get() = wholeBounds?.let { (a, b, c, d) -> Curvatures(a, b, c, d, normal, turn, along) } ?: this

    /** The most either comes to in size. */
    val most: Double get() = max(abs(lowest), abs(highest))

    /** Both bounds and [other]'s holding: the tighter of each. */
    fun within(other: Curvatures): Curvatures = Curvatures(
        max(lowest, other.lowest),
        min(lowHigh, other.lowHigh),
        max(highLow, other.highLow),
        min(highest, other.highest),
        if (turn <= other.turn) normal else other.normal,
        min(turn, other.turn),
        along ?: other.along,
        if (wholeBounds == null && other.wholeBounds == null) null else whole.tighter(other.whole),
    )

    /** The tighter of each of its four bounds and [other]'s. */
    private fun tighter(other: Curvatures) =
        doubleArrayOf(max(lowest, other.lowest), min(lowHigh, other.lowHigh), max(highLow, other.highLow), min(highest, other.highest))

    /** The same along the other normal. */
    fun flipped(): Curvatures = Curvatures(
        -highest,
        -highLow,
        -lowHigh,
        -lowest,
        normal?.let { it * -1.0 },
        turn,
        along?.flipped(),
        wholeBounds?.let { (a, b, c, d) -> doubleArrayOf(-d, -c, -b, -a) },
    )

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

/**
 * How a piece bends along a direction, not across it: the unit [axis] at its middle along which its middle's second form,
 * in y, has its eigenvalue g least in size, s the other, and the form anywhere on the piece differing from the
 * middle's by Δ, no more than a bound, its entries in the frame of the axis and the direction across it no more than
 * three (along, between, across), all as [form] gives them; the first form within [least] and [most] times y's own.
 * At an angle ψ off the axis a unit
 * tangent's normal curvature, signed along the surface's normal, is (g + (s − g) sin²ψ + δ) over the first form, |δ| no
 * more than Δ's entries along cos² ψ, between 2 cos ψ sin ψ and across sin²ψ come to; and its normal turns along it by
 * no more than (|g| + |s| sin ψ + |Δ ŷ|) times [k]. A tangent anywhere on the piece lies within its
 * [Wobble] of the direction in the middle's tangent plane its parameters there give, so a tangent within m of a
 * direction d lies within [tilt] ([off] (d) + m) of the axis. A fold bent sharply across and hardly along its axis, as a filter's pleat, bends along a curve that
 * runs with its axis as little as it does along it, however much its bend across changes over the piece.
 */
internal class Along(
    val axis: Vec3,
    private val wobbleOf: Lazy<Wobble>,
    private val form: AlongForm,
    private val least: Double,
    private val most: Double,
    private val k: Double,
    private val sign: Double = 1.0,
) {
    private val gentle get() = form.gentle
    private val sharp get() = form.sharp
    private val apart get() = form.apart

    /** How far a tangent anywhere on the piece lies off the direction its parameters give in the middle's tangent plane. */
    private val wobble: Wobble by wobbleOf

    /** The angle between [direction] and the axis, the axis read either way. */
    fun off(direction: Vec3): Double = acos(min(1.0, abs(direction dot axis) / direction.length))

    /** The most a tangent of the piece at most [angle] off the axis in space lies off it as its parameters give it. */
    fun tilt(angle: Double): Double = angle + wobble.at(angle)

    /** The least normal curvature, signed along the surface's normal, of a tangent at most [angle] off the axis. */
    fun low(angle: Double): Double = if (sign > 0.0) lowest(angle) else -highest(angle)

    /** The most normal curvature, signed along the surface's normal, of a tangent at most [angle] off the axis. */
    fun high(angle: Double): Double = if (sign > 0.0) highest(angle) else -lowest(angle)

    /** How far the form, along a tangent whose sine off the axis is at most [sine], may differ from its middle's. */
    private fun differs(sine: Double): Double = with(form) { min(apart, apartAlong + 2 * apartBetween * sine + apartAcross * sine * sine) }

    /** The most the normal turns along a unit tangent at most [angle] off the axis. */
    fun turning(angle: Double): Double = min(1.0, angle).let { sine ->
        val moved = with(form) { min(apart, apartAlong + apartBetween * (1.0 + sine) + apartAcross * sine) }
        (abs(gentle) + abs(sharp) * sine + moved) * k * ROUNDED
    }

    private fun lowest(angle: Double): Double {
        val sine = min(1.0, angle)
        val q = gentle - differs(sine) + min(0.0, sharp - gentle) * sine * sine
        return min(q / least, q / most).let { it - abs(it) * (ROUNDED - 1.0) }
    }

    private fun highest(angle: Double): Double {
        val sine = min(1.0, angle)
        val q = gentle + differs(sine) + max(0.0, sharp - gentle) * sine * sine
        return max(q / least, q / most).let { it + abs(it) * (ROUNDED - 1.0) }
    }

    /** The same along the other normal. */
    fun flipped() = Along(axis, wobbleOf, form, least, most, k, -sign)

    /**
     * How sharply it may bend along a tangent its wobble alone takes off the axis, in any direction: halving stops on
     * it, and a curve a step follows runs near the axis, not along it. Taken along the axis alone, a fold whose bend
     * eases along it stopped halving at pieces bent across too sharply for a step running a hair off it, and was traced
     * in 250,000 steps where 650 are proven.
     */
    private val alongAxis: Double get() = wobble.most.let { max(abs(low(it)), abs(high(it))) }

    /**
     * Whether halving the piece would tell no more: its bound along the axis near what its middle bends along it, or
     * the surface's [flat] bend.
     */
    fun settled(flat: Double): Boolean = alongAxis <= LOOSEST * abs(gentle) / least + flat

    /**
     * Whether it bends along its axis, and a tangent wobbling off it, by no more than [wanted], and its normal turns
     * along one by no more than [turn]: no halving would serve.
     */
    fun fits(wanted: Double, turn: Double): Boolean = alongAxis <= wanted && turning(wobble.most) <= turn
}

/**
 * How far a tangent of a piece lies off the direction in its middle's tangent plane that its parameters give there: J
 * w less the middle's J w, over |R w|, is no more than [onAxis] plus [perSine] times the sine of y = R w's angle ψ off
 * the axis, the changes of J's two columns carried by R⁻¹ along the axis and across it; nor than [most]'s sine, as
 * every way. Along a fold's axis the column across it, which turns most, is hardly taken: a filter's pleats, whose
 * tangents were each taken as far off as the column across their folds turns, were traced at 170,000 points where
 * 24,000 are proven.
 */
internal class Wobble(val most: Double, private val onAxis: Double, private val perSine: Double) {
    /**
     * The most a tangent at most [angle] off the axis lies off its parameters' direction: W ≤ asin(onAxis + perSine
     * sin(angle + W)), and sin(angle + W) ≤ sin angle + W. Below [most], asin z lies under the chord to (sin most, most),
     * which bounds W where perSine is small enough; that bound then taken once through the inequality itself.
     */
    fun at(angle: Double): Double {
        val sine = sin(most)
        if (!(sine > 0.0)) return most
        val chord = most / sine
        val within = (onAxis + perSine * min(1.0, sin(min(angle, PI / 2)))) * chord
        val below = 1.0 - perSine * chord
        val first = if (below > 0.0) min(most, within / below) else most
        return min(most, asin(min(sine, onAxis + perSine * min(1.0, sin(min(angle, PI / 2)) + first)))) * ROUNDED
    }
}

/**
 * A piece's middle second form along an [Along]'s axis, [gentle], and across it, [sharp]; and how far it may differ,
 * [apart] whole and [apartAlong], [apartBetween] and [apartAcross] in the axis's frame ([Along]). Plain numbers: a
 * piece's bound kept as boxed ones held half as much again.
 */
internal class AlongForm(
    val gentle: Double,
    val sharp: Double,
    val apartAlong: Double,
    val apartBetween: Double,
    val apartAcross: Double,
    val apart: Double,
)

/**
 * How a piece's J differs over it carried by R⁻¹, [off], the first form's least and most there times its middle's,
 * and R's numbers, [r11], [r12] and [r22] ([Stretch.bend]).
 */
private class Shape(val off: Double, val least: Double, val most: Double, val r11: Double, val r12: Double, val r22: Double)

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
    val inPlane: (() -> Pair<Double, Double>)? = null,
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
        val spreads = spread(turned)
        val apart = inverse.carried(spreads)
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
        val (upperLeast, upperMost, lowerLeast, lowerMost) =
            Eigenframe(cuu, cuv, cvv, upper).bounds(Triple(a, beta, c), spreads, apart, lower)
        return Curvatures(
            low(lowerLeast),
            high(lowerMost),
            low(upperLeast),
            high(upperMost),
            (first cross second) / cross,
            turned,
            along(Triple(cuu, cuv, cvv), lower to upper, spreads to apart, Shape(off, least, most, r11, r12, r22)),
            doubleArrayOf(low(lower - apart), high(lower + apart), low(upper - apart), high(upper + apart)),
        )
    }

    /**
     * How the piece bends along a direction ([Along]). In y the middle's form is C, of eigenvalues [lower] and [upper],
     * and anywhere on the piece C + Δ, Δ no more than [apart]; the first form there lies between [least] and [most] times
     * y's own. A unit tangent t is J w, and so Q y and J's change over the piece, no more than [off] times |y|: it lies
     * within asin [off] of Q y's direction, Q the middle's tangent plane's unit columns. At ψ off the eigenvector e of
     * the eigenvalue g least in size, s the other, the normal curvature is ŷ·(C + Δ)ŷ over the first form, at most
     * (|g| + |s| sin²ψ + apart) / least, and the normal's turn along t, |J G⁻¹ (C + Δ) y|, at most
     * (|g| + |s| sin ψ + apart) √most / least^(3/2): both within one factor k of (|g| + apart) + |s| ψ² and + |s| ψ.
     */
    private fun along(
        form: Triple<Double, Double, Double>,
        eigenvalues: Pair<Double, Double>,
        spread: Pair<Triple<Double, Double, Double>, Double>,
        shape: Shape,
    ): Along? {
        val (off, least, most) = Triple(shape.off, shape.least, shape.most)
        if (!(off < 1.0)) return null
        val (cuu, cuv, cvv) = form
        val (lower, upper) = eigenvalues
        val (spreads, apart) = spread
        val (r11, r12, r22) = Triple(shape.r11, shape.r12, shape.r22)
        val (gentle, sharp) = if (abs(lower) <= abs(upper)) lower to upper else upper to lower
        // An eigenvector of [[cuu, cuv], [cuv, cvv]] for the gentle one: the larger of its two forms, the other nought.
        val (ex, ey) = (cuv to gentle - cuu).let { one ->
            (gentle - cvv to cuv).let { other -> if (hypot(one.first, one.second) >= hypot(other.first, other.second)) one else other }
        }.let { (x, y) -> hypot(x, y).let { size -> if (size > 0.0) x / size to y / size else 1.0 to 0.0 } }
        // Δ in that eigenvector's frame: each entry (R⁻¹ e_i)ᵀ δ (R⁻¹ e_j) no more than the spreads of δ's three numbers
        // carry the sizes of those columns to, nor than Δ's own bound.
        val (a, beta, c) = Triple(1.0 / r11, -r12 / (r11 * r22), 1.0 / r22)
        val g1 = abs(a * ex + beta * ey)
        val g2 = abs(c * ey)
        val s1 = abs(-a * ey + beta * ex)
        val s2 = abs(c * ex)
        val (su, suv, sv) = spreads
        val entry = { p1: Double, p2: Double, q1: Double, q2: Double ->
            min(
                apart,
                (p1 * q1 * su + (p1 * q2 + p2 * q1) * suv + p2 * q2 * sv) * ROUNDED,
            )
        }
        val q1 = first / r11
        val q2 = (second - q1 * r12) / r22
        val axis = (q1 * ex + q2 * ey).takeIf { it.length > 0.0 }?.normalized() ?: q1
        // Read into the wobble's work alone, so that the piece keeps not this stretch it was worked from.
        val inPlane = inPlane
        val (firstOff, secondOff) = firstOff to secondOff
        return Along(
            axis,
            lazy {
                // Within the middle's tangent plane J changes by no more than [inPlane] says: a tangent there, projected
                // on that plane, lies no further off the axis than it does, so its parameters' direction lies within
                // that change of it. A fold's columns turn out of the plane across it, hardly within it; and of the
                // two, a tangent along its axis takes the column across it hardly at all.
                val (firstIn, secondIn) = inPlane?.invoke() ?: (firstOff to secondOff)
                val within = hypot(firstIn * a, firstIn * abs(beta) + secondIn * c)
                Wobble(asin(min(off, within)), firstIn * g1 + secondIn * g2, firstIn * s1 + secondIn * s2)
            },
            AlongForm(
                gentle,
                sharp,
                entry(g1, g2, g1, g2),
                entry(g1, g2, s1, s2),
                entry(s1, s2, s1, s2),
                apart,
            ),
            least,
            most,
            sqrt(most) / (least * sqrt(least)),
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

/**
 * The middle's second form in y, [cuu], [cuv] and [cvv], in the frame of unit vectors along the eigenvector of its larger
 * eigenvalue [upper] and square to it: each eigenvalue of that form changed anywhere on the piece lies no further than its
 * own diagonal entry's spread inside it, and, the two diagonal entries kept apart by a gap, no further outside it than
 * the entry between them squared over that gap; nor further either way than the change's whole size (Weyl). Where the
 * piece bends sharply one way and hardly the other, the gentle one is bounded nearly as tightly as it is seen, not by
 * the whole change of the sharp one: a round of 0.002 mm, its gentle bend seen nought, was bounded within 20 per mm of it.
 */
private class Eigenframe(cuu: Double, cuv: Double, cvv: Double, private val upper: Double) {
    private val ex: Double
    private val ey: Double
    private val alongUpper: Double
    private val between: Double
    private val alongLower: Double

    init {
        val (x, y) = (cuv to upper - cuu).let { one ->
            (upper - cvv to cuv).let { other -> if (hypot(one.first, one.second) >= hypot(other.first, other.second)) one else other }
        }.let { (x, y) -> hypot(x, y).let { size -> if (size > 0.0) x / size to y / size else 1.0 to 0.0 } }
        ex = x
        ey = y
        alongUpper = x * x * cuu + 2 * x * y * cuv + y * y * cvv
        between = (y * y - x * x) * cuv + x * y * (cvv - cuu)
        alongLower = y * y * cuu - 2 * x * y * cuv + x * x * cvv
    }

    /**
     * The least and most the larger eigenvalue comes to, then the smaller's, where R⁻¹ = [[a, β], [0, c]] is [inverse],
     * the change's three numbers in w are no more than [spreads], and its whole size in y no more than [apart]; [lower]
     * the middle's smaller eigenvalue.
     */
    fun bounds(
        inverse: Triple<Double, Double, Double>,
        spreads: Triple<Double, Double, Double>,
        apart: Double,
        lower: Double,
    ): List<Double> {
        val (a, beta, c) = inverse
        val (su, suv, sv) = spreads
        val (p1, p2) = abs(a * ex + beta * ey) to abs(c * ey)
        val (q1, q2) = abs(-a * ey + beta * ex) to abs(c * ex)
        val entry = { m1: Double, m2: Double, n1: Double, n2: Double ->
            min(apart, (m1 * n1 * su + (m1 * n2 + m2 * n1) * suv + m2 * n2 * sv) * ROUNDED)
        }
        val (spreadUpper, spreadBetween, spreadLower) = Triple(entry(p1, p2, p1, p2), entry(p1, p2, q1, q2), entry(q1, q2, q1, q2))
        val gap = (alongUpper - spreadUpper) - (alongLower + spreadLower)
        val off = abs(between) + spreadBetween
        val pushed = if (gap > 0.0) off * off / gap * ROUNDED else Double.POSITIVE_INFINITY
        return listOf(
            max(alongUpper - spreadUpper, upper - apart),
            min(alongUpper + spreadUpper + pushed, upper + apart),
            max(alongLower - spreadLower - pushed, lower - apart),
            min(alongLower + spreadLower, lower + apart),
        )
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
