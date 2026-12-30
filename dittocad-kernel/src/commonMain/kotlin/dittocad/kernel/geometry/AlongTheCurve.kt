package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.ulp

/**
 * The bound of [Meeting.bendBetween] on the curve's bend between [from] and [to] from the surfaces' [sharpest] bends, or
 * from how they bend along it ([along]): a cylinder's bound along the curve is cheap and seldom looser, the tighter of
 * the two taken; a B-spline's is read of finer pieces, only where its sharpest bend proves nothing and the surfaces lie
 * nearly flush, where the sine makes that bend count most.
 */
internal fun Meeting.sharpestOrAlong(from: OnSheets, to: OnSheets, sharpest: () -> Double?): Double? {
    val chord = from.point.distanceTo(to.point)
    val hasCylinder = first is Cylinder || second is Cylinder
    if (hasCylinder && !first.followedOver && !second.followedOver) {
        return along(from, to, chord)?.let { viaAlong -> sharpest()?.let { min(it, viaAlong) } ?: viaAlong } ?: sharpest()
    }
    if (hasCylinder) return sharpest() ?: along(from, to, chord)
    val flush = bendsAlong && minOf(crossingSine(from), crossingSine(to)) < Marcher.NEARLY_TOUCHING
    return sharpest() ?: if (flush) along(from, to, chord) else null
}

/**
 * The bound of [Meeting.bendBetween] from how each surface bends along the curve, not across it: the curve's
 * curvature vector has, along each surface's normal, that surface's normal curvature in the curve's direction, so it
 * is bounded by how they differ, over the sine of their crossing angle ([turnAlong]). While the piece turns by no more
 * than [PIECE_BEND], its direction lies within that of its tangent at either end, which bounds each surface's normal
 * curvature and how fast its normal turns along it ([bendAlong]); a bound that keeps the turn within [PIECE_BEND]
 * then proves it. A curve running nearly along a cylinder's lines, as where two cylinders about nearly parallel
 * axes meet, bends as little as it does, never as much as the cylinders do around.
 */
private fun Meeting.along(from: OnSheets, to: OnSheets, chord: Double): Double? {
    val ends = listOf(from, to).map { across(it).let { across -> across / across.length } }
    if (ends.any { !it.x.isFinite() || !it.y.isFinite() || !it.z.isFinite() }) return null
    val arc = chord * ARC_PER_CHORD
    val start = crossingSine(from)
    val end = crossingSine(to)
    val at = if (start <= end) from else to
    // The full arc bounds the turn from either end. The chord midpoint need not lie on either surface.
    return turnAlong(ends, at, chord, arc, minOf(start, end), (from.point + to.point) / 2.0)?.div(arc)
}

/**
 * The most a piece of the curve of length [arc] turns, its tangents within that turn of the nearest of [ends], its
 * points within [reach] of [middle], where the surfaces cross at a sine of at least [sine] at its ends ([along]):
 * null where no turn of [PIECE_BEND] or less is proven.
 *
 * The curve's curvature vector κ, across its unit tangent t, has along each surface's normal that surface's normal
 * curvature along t, a and b, the second's normal taken the way that makes their cosine c no less than nought. So
 * |κ|² s² = a² + b² − 2abc = (a − b)² + 2ab (1 − c), s the sine; 1 − c ≤ s² while c ≥ 0, so |κ| ≤ |a − b| / s +
 * √(2ab) where a and b are of one sign, and no more than |a − b| / s where not: two surfaces bending alike along
 * the curve bend it no more than their difference does, however nearly flush they lie. With t within m of an
 * end's tangent, a and b lie within each surface's bounds that far off ([bendAlong]), and the sine no less than
 * [sine] less the arc times both normals' turning: the turn over the arc is at most arc |κ|, an f(m) that grows
 * with m. Where f(m) is less than m the tangent never comes m off, its turn growing from nought, so the turn is no
 * more than f(m). The normals at [at] give the starting angle. The ball about [centre] bounds both curvatures.
 *
 * The turn for each m is worked in numbers, by a function and not a lambda, its four bounds named: a list of them
 * boxed each, and the lambda, were made for every m of every length a step tried.
 */
internal fun Meeting.turnAlong(
    ends: List<Vec3>,
    at: OnSheets,
    reach: Double,
    arc: Double,
    sine: Double,
    centre: Vec3 = at.point,
): Double? {
    // Each surface read finely enough for half the bend the turn allows over the sine.
    val wanted = PIECE_BEND * sine / arc / 2
    across(at)
    val normalA = checkNotNull(at.firstGradient)
    val normalB = checkNotNull(at.secondGradient)
    val facing = normalA dot normalB
    val lengths = normalA.length * normalB.length
    val apartAtStart = acos(min(1.0, abs(facing) / lengths)).takeIf { facing.isFinite() && lengths > 0.0 } ?: return null
    val a = first.bendAlong(ends, centre, reach, wanted)
    val b = second.bendAlong(ends, centre, reach, wanted).let { if (facing < 0.0) it.flipped() else it }

    fun turn(m: Double): Double {
        val turning = arc * (a.turning(m) + b.turning(m))
        val least = sine - turning
        if (!(least > 0.0)) return Double.POSITIVE_INFINITY
        val lowA = a.low(m)
        val highA = a.high(m)
        val lowB = b.low(m)
        val highB = b.high(m)
        val bend = if (apartAtStart + turning <= PI / 2) {
            maxOf(highA - lowB, highB - lowA, 0.0) / least + sqrt(2.0 * maxOf(0.0, highA * highB, lowA * lowB))
        } else {
            (maxOf(abs(lowA), abs(highA)) + maxOf(abs(lowB), abs(highB))) / least
        }
        return arc * bend * BEND_ROUNDED
    }
    // Raised from nought, f(m) climbs towards the least m it gives back; past each rise by as much again, an m that f
    // takes lower is a bound, and then so is what f gives it. A rise that no longer climbs proves nothing.
    var m = 0.0
    var next = turn(m)
    while (next <= PIECE_BEND && next > m) {
        stillWanted()
        val past = next + (next - m)
        val proven = turn(past)
        if (proven < past) return proven.takeIf { it <= PIECE_BEND }
        m = next
        next = turn(m)
    }
    return m.takeIf { m > 0.0 && next < m }
}

/** How much a bound worked in floating point is taken larger, for the rounding of the sums it was worked from. */
private val BEND_ROUNDED = 1.0 + 64 * 1.0.ulp
