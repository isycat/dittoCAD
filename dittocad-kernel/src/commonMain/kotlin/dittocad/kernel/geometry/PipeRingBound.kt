package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.ulp

// How a fillet's pipe bends where its centre path bends tighter than the ball (design/kb41-pipe-ring-bound.md).
//
// A point q of the pipe lies on the ring of a spine point c, at u = (q − c) / r square to the spine. It bends round the
// ring by 1/r and along the spine by −K·u / (1 − r K·u), K the spine's curvature vector, so by no more than
// max(1/r, M / (1 − r M)) where M ≥ K·u. The spine is where two surfaces meet, so u lies in the plane of their unit
// normals n_a, n_b at c, u = x n_a + y n_b, and K·n_a = −T·H_a·T is a surface's own bend along the spine:
// K·u ≤ |x| κ_a + |y| κ_b, with |x| = sin∠(u, n_b) / sin∠(n_a, n_b) and |y| = sin∠(u, n_a) / sin∠(n_a, n_b). Where u
// lies between the two contacts, as on the fillet's own arc, x and y are at most about one each, however tightly the
// spine bends: the tube folds only off the arc, where u turns square to both normals. Only a bend towards q counts: with
// K·u below nought the pipe bends along the spine by less than 1/r, so where the signs of x and y are certain each surface's
// bend counts only as far as it bends the spine that way, as round the inside of a rounded edge no wider than the ball.

/** The surfaces' unit normals at a knot of a traced spine. */
internal class KnotNormals(val a: Vec3, val b: Vec3)

/** The most a surface bends a curve on it towards its normal ([along]) and away from it ([against]), neither below nought. */
internal class NormalBends(val along: Double, val against: Double) {
    /** The most either way. */
    val most: Double get() = maxOf(along, against)
}

/**
 * The most each surface bends along the spine over a piece of it, the most its normal turns along it there ([turnA],
 * [turnB]), and how far the piece runs along its arc at most.
 */
internal class PieceBends(val a: NormalBends, val b: NormalBends, val turnA: Double, val turnB: Double, val extent: Double)

internal class RingReads(private val curve: IntersectionCurve) {
    val pieces by lazy { RingPieces(curve) }

    private class Bound(val centre: Vec3, val reach: Double, val radius: Double, val value: Double)

    // The sharpest bend and the bend along a step ask about the same ball.
    @Volatile
    private var last: Bound? = null

    fun bound(pipe: Pipe, p: Vec3, reach: Double): Double {
        last?.takeIf { it.centre == p && it.reach == reach && it.radius == pipe.radius }?.let { return it.value }
        return pipe.overRings(curve, p, reach).also { last = Bound(p, reach, pipe.radius, it) }
    }
}

/**
 * What a ring bound reads of a traced spine, each read once when a pipe about it is first asked its bend there: the
 * surfaces' normals at each knot and their bends over each piece, as sharply as each bends any way and, where that does not
 * tell, as it bends along the piece alone.
 */
internal class RingPieces(private val curve: IntersectionCurve) {
    private val numbers = curve.trace.numbers
    private val normals = arrayOfNulls<KnotNormals>(numbers.count)
    private val bends = arrayOfNulls<PieceBends>(numbers.pieceCount)
    private val alongs = arrayOfNulls<PieceBends>(numbers.pieceCount)

    fun normalsAt(knot: Int): KnotNormals = normals[knot] ?: numbers.point(knot).let { at ->
        TraceWork.ringKnots++
        KnotNormals(curve.first.gradient(at).normalized(), curve.second.gradient(at).normalized())
    }.also { normals[knot] = it }

    fun bendsOver(index: Int): PieceBends = bends[index] ?: run {
        TraceWork.ringPieces++
        val (middle, _, extent) = reachOf(index)
        val (a, b) = curve.first.bendAbout(middle, extent) to curve.second.bendAbout(middle, extent)
        PieceBends(NormalBends(a, a), NormalBends(b, b), a, b, extent)
    }.also { bends[index] = it }

    /** The same along the piece itself: along any direction no further off its chord than the piece turns. */
    fun bendsAlong(index: Int): PieceBends = alongs[index] ?: run {
        val (middle, chord, extent) = reachOf(index)
        val turns = numbers.curvatureOf(index) * extent
        val chords = listOf(chord)
        val a = curve.first.bendAlong(chords, middle, extent)
        val b = curve.second.bendAlong(chords, middle, extent)

        fun most(bend: BendAlong, surface: Surface): NormalBends {
            val high = maxOf(bend.high(turns), 0.0)
            val low = maxOf(-bend.low(turns), 0.0)
            if (surface !is OffsetSurface || surface.distance == 0.0) return NormalBends(high, low)
            val toward = surface.bends.bound(middle, extent, towardBase = true) * RING_ROUNDED
            return if (surface.distance < 0.0) NormalBends(min(high, toward), low) else NormalBends(high, min(low, toward))
        }

        PieceBends(most(a, curve.first), most(b, curve.second), a.turning(turns), b.turning(turns), extent)
    }.also { alongs[index] = it }

    /**
     * The middle of piece [index]'s chord, the chord, and how far its arc reaches from there: the piece turns by no more
     * than its bend, so its arc is no longer than its chord by more than that allows, and every point of it lies within that
     * arc of its chord's middle.
     */
    private fun reachOf(index: Int): Triple<Vec3, Vec3, Double> {
        val (start, end) = numbers.point(index) to numbers.point(numbers.next(index))
        return Triple((start + end) / 2.0, end - start, start.distanceTo(end) * ARC_PER_CHORD)
    }
}

/**
 * A bound on the principal curvatures of this pipe's points within [reach] of [p], about [spine], a traced centre path
 * that may bend tighter than the pipe's radius: read ring by ring from the spine's pieces whose rings can come that
 * near, as the file's head tells. Infinite where a piece gives none, as where the tube may fold. A point past the end of
 * an open spine, on the cylinder its end runs on as, bends round by 1/r and not along, as every piece's bound allows.
 */
internal fun Pipe.ringBound(spine: IntersectionCurve, p: Vec3, reach: Double): Double = spine.ringReads.bound(this, p, reach)

private fun Pipe.overRings(spine: IntersectionCurve, p: Vec3, reach: Double): Double {
    val trace = spine.trace
    var most = 1.0 / radius
    for (index in trace.nearRings(p, radius, reach)) {
        val bend = ringBend(spine, index, p, reach) ?: return Double.POSITIVE_INFINITY
        most = maxOf(most, bend)
    }
    return most * RING_ROUNDED
}

private fun Trace.nearRings(p: Vec3, radius: Double, reach: Double): List<Int> {
    val margin = reach + radius + errorBound
    if (!regularChords) return chords.holding(p, margin)
    // Round out both the distance limit and its adjustment for the arc's sagitta.
    val inner = ((radius - reach).nextDown() - errorBound).nextDown().coerceAtLeast(0.0)
    val outer = ((radius + reach).nextUp() + errorBound).nextUp()
    val innerSq = inner * inner
    val outerSq = outer * outer
    return chords.where { box ->
        box.contains(p, margin) && box.mayReachRing(p, innerSq, outerSq)
    }
}

private fun Aabb.mayReachRing(p: Vec3, innerSq: Double, outerSq: Double): Boolean {
    val x = maxOf(abs(maxX - p.x), abs(minX - p.x))
    val y = maxOf(abs(maxY - p.y), abs(minY - p.y))
    val z = maxOf(abs(maxZ - p.z), abs(minZ - p.z))
    val farthestSq = x * x + y * y + z * z
    return !farthestSq.isFinite() || !(farthestSq < innerSq || chordGapSq(p) > outerSq)
}

// A reconstructed point is the first knot plus at most one chord in either direction on each axis.
private fun Aabb.chordGapSq(p: Vec3): Double {
    fun gap(low: Double, high: Double, at: Double): Double {
        val span = high - low
        return maxOf(low - span - at, at - (high + span), 0.0)
    }
    val x = gap(minX, maxX, p.x)
    val y = gap(minY, maxY, p.y)
    val z = gap(minZ, maxZ, p.z)
    return x * x + y * y + z * z
}

/**
 * The most the pipe bends at a point within [reach] of [p] whose ring is that of a point of piece [index]: 0 where no
 * such ring comes that near, null where none is proven. Each half of the piece's arc lies within half its run of the knot
 * at its end of the piece, and is read from that knot's normals: the widening the run brings, divided by the sine the
 * surfaces cross at, is halved.
 */
private fun Pipe.ringBend(spine: IntersectionCurve, index: Int, p: Vec3, reach: Double): Double? {
    val trace = spine.trace
    val piece = trace.pieces[index]
    if (piece.bend > PIECE_BEND) return null
    // A ring point within reach of p has its centre within a radius and that reach of p, and no nearer than a radius less
    // it. The piece keeps within its own sagitta of its chord: the trace's error bound is its most bent piece's.
    val off = sagitta(piece.curvature, piece.length)
    val nearest = piece.chordDistance(p) - off
    val farthest = maxOf(p.distanceTo(piece.start.point), p.distanceTo(piece.end.point)) + off
    if (nearest > radius + reach || farthest < radius - reach) return 0.0
    val reads = spine.ringReads.pieces
    val next = trace.numbers.next(index)
    val startPoint = trace.numbers.point(index)
    val endPoint = trace.numbers.point(next)
    val read = { bends: PieceBends ->
        val first = halfBend(startPoint, reads.normalsAt(index), bends, p, reach)
        val second = if (first != null) halfBend(endPoint, reads.normalsAt(next), bends, p, reach) else null
        if (first != null && second != null) maxOf(first, second) else null
    }
    return read(reads.bendsOver(index)) ?: read(reads.bendsAlong(index))
}

/**
 * The most the pipe bends at a point within [reach] of [p] whose ring is that of a spine point within half [bends]' run
 * of [knot], where the surfaces' normals are [normals]: 0 where no such ring comes that near, null where none is proven.
 */
private fun Pipe.halfBend(knot: Vec3, normals: KnotNormals, bends: PieceBends, p: Vec3, reach: Double): Double? {
    val run = bends.extent / 2
    val ox = p.x - knot.x
    val oy = p.y - knot.y
    val oz = p.z - knot.z
    val apart = sqrt(ox * ox + oy * oy + oz * oz)
    val turnA = bends.turnA * run
    val turnB = bends.turnB * run
    val na = normals.a
    val nb = normals.b
    // The ring is square to the spine, along both normals' cross at its centre, which turns from the knot's by no more
    // than the normals do: p lies within reach of that plane, the centre within the run of the knot.
    val sx = na.y * nb.z - na.z * nb.y
    val sy = na.z * nb.x - na.x * nb.z
    val sz = na.x * nb.y - na.y * nb.x
    val sqLen = sqrt(sx * sx + sy * sy + sz * sz)
    val turns = turnA + turnB
    val offPlane = abs(ox * sx + oy * sy + oz * sz) - (reach + run) * (sqLen + turns) - apart * turns
    return when {
        offPlane > 0.0 -> 0.0
        apart == 0.0 -> null
        else -> {
            // The way from the centre to the point, within this chord of the way from the knot to p.
            val cone = coneAngle((reach + run + abs(apart - radius)) / radius)
            val tx = ox / apart
            val ty = oy / apart
            val tz = oz / apart
            val crossing = sineLeast(atan2(sqLen, na.x * nb.x + na.y * nb.y + na.z * nb.z), turns)
            // Which side of each normal the way lies on, where it does so however the three turn: a square turned by no more
            // than its own length allows leans by no more than twice its share.
            val lean = cone + 2.0 * turns / sqLen
            val tbx = ty * nb.z - tz * nb.y
            val tby = tz * nb.x - tx * nb.z
            val tbz = tx * nb.y - ty * nb.x
            val atx = na.y * tz - na.z * ty
            val aty = na.z * tx - na.x * tz
            val atz = na.x * ty - na.y * tx
            val besideB = (tbx * sx + tby * sy + tbz * sz) / sqLen
            val besideA = (atx * sx + aty * sy + atz * sz) / sqLen
            val angleB = atan2(sqrt(tbx * tbx + tby * tby + tbz * tbz), tx * nb.x + ty * nb.y + tz * nb.z)
            val angleA = atan2(sqrt(atx * atx + aty * aty + atz * atz), tx * na.x + ty * na.y + tz * na.z)
            val alongB = sineMost(angleB, cone + turnB) * bends.a.beside(besideB, lean + turnB)
            val alongA = sineMost(angleA, cone + turnA) * bends.b.beside(besideA, lean + turnA)
            val most = (alongB + alongA) / crossing
            (most / (1.0 - radius * most)).takeIf { crossing > 0.0 && radius * most < 1.0 }
        }
    }
}

/** The most these bend towards a way that lies by [side] on the normal's side, told only as nearly as [unsure]. */
private fun NormalBends.beside(side: Double, unsure: Double): Double = when {
    side > unsure -> along
    side < -unsure -> against
    else -> most
}

/** The angle between unit vectors [chord] apart. */
private fun coneAngle(chord: Double): Double = if (chord >= 2.0) PI else 2.0 * asin(chord / 2.0)

/** The largest sine of an angle within [widened] of [at], angles kept within a half turn. */
private fun sineMost(at: Double, widened: Double): Double {
    val low = maxOf(at - widened, 0.0)
    val high = min(at + widened, PI)
    return if (low <= PI / 2 && high >= PI / 2) 1.0 else maxOf(sin(low), sin(high))
}

/** The least sine of an angle within [widened] of [at]: nought where that reaches nought or a half turn. */
private fun sineLeast(at: Double, widened: Double): Double {
    val low = at - widened
    val high = at + widened
    return if (low <= 0.0 || high >= PI) 0.0 else minOf(sin(low), sin(high))
}

/** Rounding the bound out: a few dozen roundings of the sums and quotients it is made of. */
private val RING_ROUNDED = 1.0 + 64 * 1.0.ulp

internal class RingBand(val bend: Double, val stretch: Double)

// Bound only the chart's arc where the other side of a closed pipe can fold.
internal fun Pipe.ringBand(angles: ClosedFloatingPointRange<Double>): RingBand? {
    val path = spine as? IntersectionCurve ?: return null
    val wall = reference as? Cylinder ?: return null
    val cylinder = path.first as? Cylinder ?: return null
    val rim = path.second as? Torus ?: return null
    val axis = cylinder.frame.z
    val m = cylinder.radius
    val parallel = (axis cross wall.frame.z).length == 0.0 && (axis cross rim.frame.z).length == 0.0
    val concentric = ((wall.frame.origin - cylinder.frame.origin) cross axis).length == 0.0
    val aligned = parallel && concentric && wall.radius > m
    if (path.period == null || varies || !aligned) return null
    val off = ((rim.frame.origin - cylinder.frame.origin) cross axis).length
    if (!rim.encircles(m, off)) return null
    val at = path.point(0.0)
    // Neither the height nor the direction round the cylinder can change sign on this branch.
    val height = (at - rim.frame.origin) dot axis
    val turn = ((at - cylinder.frame.origin) cross path.derivative(0.0)) dot axis
    val arc = if (height * turn > 0.0) angles else -angles.endInclusive..-angles.start
    return OuterBand(m, off, rim).bound(arc, radius)
}

private fun Torus.encircles(m: Double, off: Double) = off < m && m + off < major && major - m + off < minor

private class OuterBand(private val m: Double, d: Double, rim: Torus) {
    private val gap = rim.major - m + d
    private val height = sqrt((rim.minor - gap) * (rim.minor + gap))
    private val slope = gap * d / height

    // For radial distance p from the rim axis, |p'| ≤ d and 4p'' = (m² − d²)²/p³ − p.
    private val up = gap * m * d / ((m - d) * height)
    private val down = gap * m * d / ((m + d) * height) + rim.minor * rim.minor * d * d / (height * height * height)

    // For speed s and height h above the rim, the spine bends toward the ring by −m cos(v)/s² + m h'' sin(v)/s³.
    fun bound(arc: ClosedFloatingPointRange<Double>, radius: Double): RingBand? {
        val angle = maxOf(abs(arc.start), abs(arc.endInclusive))
        if (angle >= PI / 2) return null
        val high = maxOf(up * sin(arc.endInclusive), -down * sin(arc.start), 0.0)
        val toward = (high / (m * m) - m * cos(angle) / (m * m + slope * slope)) * RING_ROUNDED
        if (radius * toward >= 1.0) return null
        val bend = maxOf(1.0 / radius, toward / (1.0 - radius * toward))
        val spine = hypot(1.0 / m, maxOf(up, down) / (m * m))
        // Per unit of spine the radial normal turns by at most 1/m, the tangent by at most the spine's bend.
        return RingBand(bend * RING_ROUNDED, 1.0 + radius * (1.0 / m + spine))
    }
}

/**
 * A bound on how sharply a tube about this ellipse bends along it within [reach] of [p]; infinite where it may fold there.
 *
 * In the ellipse's plane a point whose foot has the radius of curvature ρ, and that lies s from the foot towards its
 * centre of curvature, lies g = ρ − s short of that centre, and the tube bends along the ellipse by no more than 1/g
 * there. Going a way w across the plane s changes by no more than w, and the foot by no more than w ρ/g along the arc.
 * Along the arc ρ changes at no more than 3(a² − b²)/(2ab), a and b the half axes. While g keeps half its size, the foot
 * goes no further than A = 2wρ/g / (1 − 2w/g · that rate), and g loses no more than w and A times that rate. Feet pass from
 * one side of the ellipse to the other only across the piece of its long axis between its ends' centres of curvature.
 */
internal fun Ellipse.bendAlongTube(p: Vec3, reach: Double): Double {
    val absMajor = abs(major)
    val absMinor = abs(minor)
    val long = maxOf(absMajor, absMinor)
    val short = minOf(absMajor, absMinor)
    val ox = p.x - frame.origin.x
    val oy = p.y - frame.origin.y
    val oz = p.z - frame.origin.z
    val x = ox * frame.x.x + oy * frame.x.y + oz * frame.x.z
    val y = ox * frame.y.x + oy * frame.y.y + oz * frame.y.z
    val along = if (absMajor >= absMinor) abs(x) else abs(y)
    val aside = if (absMajor >= absMinor) abs(y) else abs(x)
    val turning = (long * long - short * short) / long
    val foot = parameter(p)
    val speed = derivative(foot)
    val round = speed.length.let { it * it * it } / (long * short)
    val towards = (frame.z cross speed).normalized() * if (major * minor < 0.0) -1.0 else 1.0
    val gap = round - ((p - point(foot)) dot towards)
    // Three times an angle's sine and cosine comes to no more than one and a half.
    val rate = (turning + turning / 2.0) / short
    val share = 1.0 - 2.0 * reach * rate / gap
    val left = gap - reach - rate * (2.0 * reach * round / gap) / share
    val clear = hypot(maxOf(along - turning, 0.0), aside) > reach
    val held = minOf(gap, share) > 0.0 && left >= gap / 2.0
    return if (clear && held) 1.0 / left else Double.POSITIVE_INFINITY
}
