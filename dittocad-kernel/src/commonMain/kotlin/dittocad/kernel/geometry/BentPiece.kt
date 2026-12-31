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
internal class Offset(private val piecing: Piecing, val distance: Double, private val nearBounds: Boolean = false) {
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

    // A fold can settle the span at infinity yet lie outside the ball being traced: asked only of a trimmed offset ([nearBounds]).
    fun settledNear(piece: Piece, bend: Double): Boolean = when {
        !settled(piece) -> false
        !nearBounds -> true
        piece.fixed || distance == 0.0 || bend.isFinite() || piece.size <= piecing.precision -> true
        else -> piece.seen?.let { seen ->
            (0 until seen.size / 2).all { sharpest(seen, it) * piecing.precision >= 1.0 }
        } ?: false
    }

    private fun sharpest(seen: DoubleArray, index: Int): Double =
        max(abs(offsetBy(distance, seen[2 * index])), abs(offsetBy(distance, seen[2 * index + 1])))

    /** [worked], made once: a lambda made at each piece asked about was about 1.8 GB in 40 s of the RC buggy's collision search. */
    private val work: (Piece) -> Boolean = ::worked

    private fun worked(piece: Piece): Boolean {
        val seen = piece.seen ?: return false
        var least = Double.POSITIVE_INFINITY
        var most = 0.0
        for (k in 0 until seen.size / 2) {
            val sharper = sharpest(seen, k)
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
private fun Offset.reachesCentre(seen: DoubleArray): Boolean {
    val count = seen.size / 2
    for (side in 0..1) {
        var under = false
        var over = false
        for (k in 0 until count) {
            val left = 1.0 - distance * seen[2 * k + side]
            if (left <= 0.0) under = true
            if (left >= 0.0) over = true
            if (under && over) return true
        }
    }
    return false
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

    /** The surface parameters this piece covers, in the surface's own u and v. */
    val span: ParameterSpan

    /** How wide [box] is: its diagonal. */
    val size: Double

    init {
        TracingWork.pieces++
        // Worked on copies, so that what is worked of the patch is not kept with the piece.
        val own = patch.fresh()
        val left = rest?.fresh()
        val touches = left != null && (own.span.fromV == pole || own.span.toV == pole)
        // A piece of a patch turned u for v, about a side across u that closes, has the other normal.
        val turned = closings.size == 1 && closings.single().acrossU
        span = if (turned) ParameterSpan(patch.span.fromV, patch.span.toV, patch.span.fromU, patch.span.toU) else patch.span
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
        val num = own.numerators
        val mid = num.middle
        val rad = num.off(null)[0]
        val minX = max(hull.minX, mid.x - rad)
        val minY = max(hull.minY, mid.y - rad)
        val minZ = max(hull.minZ, mid.z - rad)
        val maxX = min(hull.maxX, mid.x + rad)
        val maxY = min(hull.maxY, mid.y + rad)
        val maxZ = min(hull.maxZ, mid.z + rad)
        box = Aabb(minX, minY, minZ, maxX, maxY, maxZ)
        val dx = maxX - minX
        val dy = maxY - minY
        val dz = maxZ - minZ
        size = sqrt(dx * dx + dy * dy + dz * dz)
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
private fun SpanPatch.closingSides(): List<ClosingSide> {
    val precision = Tolerance.DEFAULT.linear
    val vStart = closingAlongV(false, precision)
    val vEnd = closingAlongV(true, precision)
    val uStart = closingAlongU(false, precision)
    val uEnd = closingAlongU(true, precision)
    val hasV = vStart != null || vEnd != null
    val hasU = uStart != null || uEnd != null
    if (!hasV && !hasU) return emptyList()
    val sides = ArrayList<ClosingSide>()
    if (vStart != null) sides.add(ClosingSide(false, false, vStart))
    if (vEnd != null) sides.add(ClosingSide(false, true, vEnd))
    if (uStart != null) sides.add(ClosingSide(true, false, uStart))
    if (uEnd != null) sides.add(ClosingSide(true, true, uEnd))
    return sides
}

/** Whether the side of the patch where u is its span's end ([atEnd]) or start closes to a point, without transposing. */
private fun SpanPatch.closingAlongU(atEnd: Boolean, within: Double): Vec3? {
    if (degreeU <= 0) return null
    val across = degreeV + 1
    val rowBase = (if (atEnd) degreeU else 0) * across
    val pole = patchPointAt(rowBase)
    for (j in 0..degreeV) {
        if (!(patchPointAt(rowBase + j).distanceTo(pole) <= within)) return null
    }
    return pole
}

private fun SpanPatch.patchPointAt(k: Int): Vec3 {
    val at = k * PATCH_STRIDE
    val w = weighted[at + PATCH_AXES]
    return Vec3(weighted[at] / w, weighted[at + 1] / w, weighted[at + 2] / w)
}

/** A side of a patch that closes to [point]: where u ([acrossU]) or v is its span's end ([atEnd]) or start. */
internal class ClosingSide(val acrossU: Boolean, val atEnd: Boolean, val point: Vec3)

/** How wide [patch] is: its hull's diagonal. */
private fun width(patch: SpanPatch): Double {
    val h = patch.hull()
    val dx = h.maxX - h.minX
    val dy = h.maxY - h.minY
    val dz = h.maxZ - h.minZ
    return sqrt(dx * dx + dy * dy + dz * dz)
}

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
private fun seen(patch: SpanPatch, turned: Boolean, known: DoubleArray?): DoubleArray {
    val span = patch.span
    val sign = if (turned) -1.0 else 1.0
    val out = known?.copyOf() ?: DoubleArray(SEEN_VALUES) { Double.NaN }
    out[0] = 0.0
    out[1] = 0.0
    writePrincipal(patch.numerators.atMiddle, sign, out, 0)
    patch.recordCorner(span.fromU, span.fromV, sign, out, 2)
    patch.recordCorner(span.fromU, span.toV, sign, out, 2 * 2)
    patch.recordCorner(span.toU, span.fromV, sign, out, 2 * PATCH_AXES)
    patch.recordCorner(span.toU, span.toV, sign, out, 2 * PATCH_STRIDE)
    return out
}

private fun SpanPatch.recordCorner(u: Double, v: Double, sign: Double, out: DoubleArray, at: Int) {
    if (!out[at].isNaN()) return
    out[at] = 0.0
    out[at + 1] = 0.0
    val buf = seenDerivScratch.get()
    derivativesInto(u, v, buf)
    writePrincipalFlat(buf, sign, out, at)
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

/** Writes the two principal curvatures from [d] scaled by [sign] into [out] at [at], leaving zeros where singular. */
private fun writePrincipal(d: Array<Array<Vec3>>, sign: Double, out: DoubleArray, at: Int) {
    val su = d[1][0]
    val sv = d[0][1]
    val cross = su cross sv
    if (cross.length == 0.0) return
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
    val low = mean - apart
    val high = mean + apart
    if (low.isFinite() && high.isFinite()) {
        out[at] = sign * low
        out[at + 1] = sign * high
    }
}

/** Writes the two principal curvatures from flat derivatives [buf] scaled by [sign] into [out] at [at]. */
private fun writePrincipalFlat(buf: DoubleArray, sign: Double, out: DoubleArray, at: Int) {
    val suX = buf[PATCH_AXES]
    val suY = buf[PATCH_AXES + 1]
    val suZ = buf[PATCH_AXES + 2]
    val svBase = 2 * PATCH_AXES
    val svX = buf[svBase]
    val svY = buf[svBase + 1]
    val svZ = buf[svBase + 2]
    val cx = suY * svZ - suZ * svY
    val cy = suZ * svX - suX * svZ
    val cz = suX * svY - suY * svX
    val crossLen = sqrt(cx * cx + cy * cy + cz * cz)
    if (crossLen == 0.0) return
    val nx = cx / crossLen
    val ny = cy / crossLen
    val nz = cz / crossLen
    val e = suX * suX + suY * suY + suZ * suZ
    val f = suX * svX + suY * svY + suZ * svZ
    val g = svX * svX + svY * svY + svZ * svZ
    val uuBase = PATCH_AXES * PATCH_AXES
    val uvBase = PATCH_STRIDE * PATCH_AXES
    val vvBase = (PATCH_STRIDE + 1) * PATCH_AXES
    val l = buf[uuBase] * nx + buf[uuBase + 1] * ny + buf[uuBase + 2] * nz
    val m = buf[uvBase] * nx + buf[uvBase + 1] * ny + buf[uvBase + 2] * nz
    val nn = buf[vvBase] * nx + buf[vvBase + 1] * ny + buf[vvBase + 2] * nz
    val area = e * g - f * f
    val mean = (e * nn - 2 * f * m + g * l) / (2 * area)
    val gauss = (l * nn - m * m) / area
    val apart = sqrt(max(0.0, mean * mean - gauss))
    val low = mean - apart
    val high = mean + apart
    if (low.isFinite() && high.isFinite()) {
        out[at] = sign * low
        out[at + 1] = sign * high
    }
}

/**
 * The bend of a piece where the surface's own derivatives keep their rank: J = [S_u S_v], its second derivatives' share
 * along the normal at the middle, and the most the normal turns over the piece times the second derivatives; [kept],
 * reading the piece's own patch, the same numbers as [patch] with nothing worked out of them.
 */
private fun plainBend(patch: SpanPatch, kept: () -> SpanPatch): Curvatures? {
    val span = patch.span
    val num = patch.numerators
    val d = num.atMiddle
    val su = d[1][0]
    val sv = d[0][1]
    val normal = (su cross sv).takeIf { it.length > 0.0 }?.normalized() ?: return null
    val lenOff = num.off(null)
    val normOff = num.off(normal)
    val m10 = su.length + lenOff[index(1, 0)]
    val m01 = sv.length + lenOff[index(0, 1)]
    val m20 = d[2][0].length + lenOff[index(2, 0)]
    val m11 = d[1][1].length + lenOff[index(1, 1)]
    val m02 = d[0][2].length + lenOff[index(0, 2)]
    val off10 = abs(su dot normal) + normOff[index(1, 0)]
    val off01 = abs(sv dot normal) + normOff[index(0, 1)]
    val hu = (span.toU - span.fromU) * HALF
    val hv = (span.toV - span.fromV) * HALF
    // Asked of few pieces, if ever: read then on a copy of the piece's own patch, [kept], so that the piece keeps its
    // numbers alone and no copy of them. Keeping this patch, with all its derivatives worked out, held the RC buggy's
    // collision search at 2.7 GB live, its curvature pieces over a gigabyte of it (2026-12-01).
    val across = su.normalized()
    val stretch = Stretch(
        su,
        sv,
        m20 * hu + m11 * hv,
        m11 * hu + m02 * hv,
        m01,
        Rise(off10, off01, m10),
    ) {
        // The second derivatives' parts within the middle's tangent plane, by their parts along two ways across it.
        val bare = kept().fresh()
        val w0 = bare.quotientBounds(across)
        val w1 = bare.quotientBounds(normal cross across)
        val h20 = hypot(w0.of(2, 0), w1.of(2, 0))
        val h11 = hypot(w0.of(1, 1), w1.of(1, 1))
        val h02 = hypot(w0.of(0, 2), w1.of(0, 2))
        h20 * hu + h11 * hv to h11 * hu + h02 * hv
    }
    val c20 = d[2][0] dot normal
    val c11 = d[1][1] dot normal
    val c02 = d[0][2] dot normal
    val centre = Triple(c20, c11, c02)
    // Of one weight, the form's change is bounded whole, the normal's turning with it; else each part alone.
    val whole = num.plainForm()
    val metric = whole?.first ?: num.firstOff()
    if (whole != null) return stretch.bend(centre, metric) { whole.second }
    return stretch.bend(centre, metric) { turn ->
        Triple(
            patch.secondOff(2, normal, c20) + turnOff(d[2][0], m20, normal, c20, turn),
            patch.secondOff(1, normal, c11) + turnOff(d[1][1], m11, normal, c11, turn),
            patch.secondOff(0, normal, c02) + turnOff(d[0][2], m02, normal, c02, turn),
        )
    }
}

// The normal n turning by t changes n · S_ab by (n − n₀) · s_ab and (n − n₀) · (S_ab − s_ab): the first no more than
// t times s_ab's part across n₀, and its part along n₀ times t² / 2, (n − n₀) · n₀ being −|n − n₀|² / 2.
private fun turnOff(s: Vec3, bound: Double, normal: Vec3, along: Double, turn: Double): Double =
    min(bound, (s - normal * along).length + abs(along) * turn * HALF + (bound - s.length)) * turn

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
    val distFrom = abs(span.fromV - pole)
    val distTo = abs(span.toV - pole)
    val nearest = min(distFrom, distTo)
    val farthest = max(distFrom, distTo)
    val away = span.middleV - pole
    val across = d[0][0] + d[0][1] * away
    val normal = (d[1][0] cross across).takeIf { it.length > 0.0 }?.normalized() ?: return null
    val m = rest.quotientBounds()
    val off = rest.quotientBounds(normal)
    val ownBounds = patch.quotientBounds()
    val hu = (span.toU - span.fromU) * HALF
    val hv = (span.toV - span.fromV) * HALF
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
    val spread0 = rest.secondOff(2, normal, tuu) / nearest + abs(tuu) * hv / (nearest * abs(away))
    val spread1 = rest.secondOff(1, normal, centre.second)
    val spread2 = patch.secondOff(0, normal, centre.third)
    // S_u × S_v is (v − v₀) T_u × (T + (v − v₀) T_v): the surface's own normal is this one on the far side of v₀ from its start.
    return stretch.bend(centre) { turn ->
        Triple(spread0 + m.of(2, 0) * turn / nearest, spread1 + m.of(1, 1) * turn, spread2 + ownBounds.of(0, 2) * turn)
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
    val from = 1.0 - distance * low
    val to = 1.0 - distance * high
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
     * for a most turn of the normal off its middle's; none where its derivatives cross to nothing.
     */
    fun bend(
        centre: Triple<Double, Double, Double>,
        metric: Triple<Double, Double, Double>? = null,
        spread: (Double) -> Triple<Double, Double, Double>,
    ): Curvatures? {
        val e = first dot first
        val f = first dot second
        val g = second dot second
        val r11 = sqrt(e)
        val r12 = f / r11
        val r22 = sqrt(max(0.0, g - r12 * r12))
        val crossVec = first cross second
        val cross = crossVec.length
        if (!(r11 > 0.0 && r22 > 0.0 && cross > 0.0)) return null
        // R⁻¹ = [[a, ±b], [0, c]]: w_u = a y_u ± b y_v, w_v = c y_v; J's change over the piece carries y by no more than off.
        val a = 1.0 / r11
        val beta = -r12 / (r11 * r22)
        val c = 1.0 / r22
        val b = abs(beta)
        val off = hypot(firstOff * a, firstOff * b + secondOff * c)
        // The first form anywhere, in y, lies between (1 ± off)² and, given [metric], one less and one more than it carried: the tighter.
        val by = if (metric != null) carriedForm(a, b, c, metric) else Double.POSITIVE_INFINITY
        val shrunk = if (off < 1.0) (1.0 - off) * (1.0 - off) else 0.0
        val least = max(shrunk, 1.0 - by)
        if (!(least > 0.0)) return null
        val most = min((1.0 + off) * (1.0 + off), 1.0 + by)
        val turned = turn(off, cross)
        val spreads = spread(turned)
        val apart = carriedForm(a, b, c, spreads)
        // The middle's second form in y, signed, R⁻¹ = [[a, β], [0, c]]: its two eigenvalues, exact.
        val l = centre.first
        val mm = centre.second
        val n = centre.third
        val cuu = a * a * l
        val cuv = a * (beta * l + c * mm)
        val cvv = beta * beta * l + 2 * beta * c * mm + c * c * n
        val mean = (cuu + cvv) * HALF
        val radius = hypot((cuu - cvv) * HALF, cuv)
        val lower = mean - radius
        val upper = mean + radius
        val shape = Shape(off, least, most, r11, r12, r22)
        val formY = SecondFormY(cuu, cuv, cvv, lower, upper)
        val eb = Eigenframe(cuu, cuv, cvv, upper).bounds(shape, spreads, apart, lower)
        return Curvatures(
            lowBound(eb.lowerLeast, least, most),
            highBound(eb.lowerMost, least, most),
            lowBound(eb.upperLeast, least, most),
            highBound(eb.upperMost, least, most),
            crossVec / cross,
            turned,
            along(formY, spreads, apart, shape),
            doubleArrayOf(
                lowBound(lower - apart, least, most),
                highBound(lower + apart, least, most),
                lowBound(upper - apart, least, most),
                highBound(upper + apart, least, most),
            ),
        )
    }

    private fun along(form: SecondFormY, spreads: Triple<Double, Double, Double>, apart: Double, shape: Shape): Along? {
        val off = shape.off
        if (!(off < 1.0)) return null
        val lowerSmaller = abs(form.lower) <= abs(form.upper)
        val gentle = if (lowerSmaller) form.lower else form.upper
        val sharp = if (lowerSmaller) form.upper else form.lower
        // An eigenvector of [[cuu, cuv], [cuv, cvv]] for the gentle one: the larger of its two forms, the other nought.
        val n1 = hypot(form.cuv, gentle - form.cuu)
        val n2 = hypot(gentle - form.cvv, form.cuv)
        val rx = if (n1 >= n2) form.cuv else gentle - form.cvv
        val ry = if (n1 >= n2) gentle - form.cuu else form.cuv
        val rn = max(n1, n2)
        val ex = if (rn > 0.0) rx / rn else 1.0
        val ey = if (rn > 0.0) ry / rn else 0.0
        val a = 1.0 / shape.r11
        val beta = -shape.r12 / (shape.r11 * shape.r22)
        val c = 1.0 / shape.r22
        val g1 = abs(a * ex + beta * ey)
        val g2 = abs(c * ey)
        val s1 = abs(-a * ey + beta * ex)
        val s2 = abs(c * ex)
        val su = spreads.first
        val suv = spreads.second
        val sv = spreads.third
        val q1 = first / shape.r11
        val q2 = (second - q1 * shape.r12) / shape.r22
        val axis = (q1 * ex + q2 * ey).takeIf { it.length > 0.0 }?.normalized() ?: q1
        val inPlaneFn = inPlane
        val fOff = firstOff
        val sOff = secondOff
        return Along(
            axis,
            lazy {
                val (firstIn, secondIn) = inPlaneFn?.invoke() ?: (fOff to sOff)
                val within = hypot(firstIn * a, firstIn * abs(beta) + secondIn * c)
                Wobble(asin(min(off, within)), firstIn * g1 + secondIn * g2, firstIn * s1 + secondIn * s2)
            },
            AlongForm(
                gentle,
                sharp,
                min(apart, (g1 * g1 * su + 2 * g1 * g2 * suv + g2 * g2 * sv) * ROUNDED),
                min(apart, (g1 * s1 * su + (g1 * s2 + g2 * s1) * suv + g2 * s2 * sv) * ROUNDED),
                min(apart, (s1 * s1 * su + 2 * s1 * s2 * suv + s2 * s2 * sv) * ROUNDED),
                apart,
            ),
            shape.least,
            shape.most,
            sqrt(shape.most) / (shape.least * sqrt(shape.least)),
        )
    }

    /**
     * The most the normal turns over the piece, given [off], how far J differs from its middle's carried by R⁻¹, and
     * [cross], the columns' cross's length at the middle.
     */
    private fun turn(off: Double, cross: Double): Double {
        val sideways = if (off < 1.0) {
            (rise.first * mostSecond + rise.second * rise.mostFirst) / (cross * (1.0 - off) * (1.0 - off))
        } else {
            2.0
        }
        val turned = 2.0 * (firstOff * mostSecond + first.length * secondOff) / cross
        return min(2.0, min(turned, if (sideways < 1.0) SQRT2 * sideways else 2.0))
    }
}

private fun lowBound(x: Double, least: Double, most: Double): Double =
    (if (x < 0.0) x / least else x / most) * (if (x < 0.0) ROUNDED else 1.0 / ROUNDED)

private fun highBound(x: Double, least: Double, most: Double): Double =
    (if (x > 0.0) x / least else x / most) * (if (x > 0.0) ROUNDED else 1.0 / ROUNDED)

private class SecondFormY(val cuu: Double, val cuv: Double, val cvv: Double, val lower: Double, val upper: Double)

private class EigenBounds(val upperLeast: Double, val upperMost: Double, val lowerLeast: Double, val lowerMost: Double)

/**
 * The middle's second form in y, [cuu], [cuv] and [cvv], in the frame of unit vectors along the eigenvector of its larger
 * eigenvalue [upper] and square to it.
 */
private class Eigenframe(cuu: Double, cuv: Double, cvv: Double, private val upper: Double) {
    private val ex: Double
    private val ey: Double
    private val alongUpper: Double
    private val between: Double
    private val alongLower: Double

    init {
        val n1 = hypot(cuv, upper - cuu)
        val n2 = hypot(upper - cvv, cuv)
        val rx = if (n1 >= n2) cuv else upper - cvv
        val ry = if (n1 >= n2) upper - cuu else cuv
        val rn = max(n1, n2)
        val x = if (rn > 0.0) rx / rn else 1.0
        val y = if (rn > 0.0) ry / rn else 0.0
        ex = x
        ey = y
        alongUpper = x * x * cuu + 2 * x * y * cuv + y * y * cvv
        between = (y * y - x * x) * cuv + x * y * (cvv - cuu)
        alongLower = y * y * cuu - 2 * x * y * cuv + x * x * cvv
    }

    /** The least and most the larger eigenvalue comes to, then the smaller's. */
    fun bounds(shape: Shape, spreads: Triple<Double, Double, Double>, apart: Double, lower: Double): EigenBounds {
        val a = 1.0 / shape.r11
        val beta = -shape.r12 / (shape.r11 * shape.r22)
        val c = 1.0 / shape.r22
        val su = spreads.first
        val suv = spreads.second
        val sv = spreads.third
        val p1 = abs(a * ex + beta * ey)
        val p2 = abs(c * ey)
        val q1 = abs(-a * ey + beta * ex)
        val q2 = abs(c * ex)
        val spreadUpper = min(apart, (p1 * p1 * su + 2 * p1 * p2 * suv + p2 * p2 * sv) * ROUNDED)
        val spreadBetween = min(apart, (p1 * q1 * su + (p1 * q2 + p2 * q1) * suv + p2 * q2 * sv) * ROUNDED)
        val spreadLower = min(apart, (q1 * q1 * su + 2 * q1 * q2 * suv + q2 * q2 * sv) * ROUNDED)
        val gap = (alongUpper - spreadUpper) - (alongLower + spreadLower)
        val off = abs(between) + spreadBetween
        val pushed = if (gap > 0.0) off * off / gap * ROUNDED else Double.POSITIVE_INFINITY
        return EigenBounds(
            max(alongUpper - spreadUpper, upper - apart),
            min(alongUpper + spreadUpper + pushed, upper + apart),
            max(alongLower - spreadLower - pushed, lower - apart),
            min(alongLower + spreadLower, lower + apart),
        )
    }
}

/** The most a form whose three numbers, uu, uv and vv, are no more than [form]'s comes to in y = R w, R⁻¹ = [[a, ±b], [0, c]]. */
private fun carriedForm(a: Double, b: Double, c: Double, form: Triple<Double, Double, Double>): Double {
    val uu = form.first
    val uv = form.second
    val vv = form.third
    val yuu = a * a * uu
    val yuv = a * (b * uu + c * uv)
    val yvv = b * b * uu + 2 * b * c * uv + c * c * vv
    return (yuu + yvv) * HALF + hypot((yuu - yvv) * HALF, yuv)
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
private val PATCH_AXES get() = 3
private val PATCH_STRIDE get() = 4
private val SEEN_VALUES get() = 10
private val seenDerivScratch = perThread { DoubleArray(6 * PATCH_AXES) }
