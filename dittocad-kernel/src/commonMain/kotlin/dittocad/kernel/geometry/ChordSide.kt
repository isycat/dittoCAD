package dittocad.kernel.geometry

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The far curve of a side of a blend's cutter: each point [lift] out from [contact]'s at the same parameter, along the
 * line from [pole]'s point through the middle of the chord between [contact] and [other], away from [pole] where it
 * lies inside the body (a fillet's ball centre) and towards it where it lies outside (a chamfer's edge). That line is
 * square to the chord, so the side turns as the blend's section turns. A side along the face's normal turns as the face
 * does, and past a round smaller than it is long its lines all meet at the round's core and fold.
 * [over] is the stretch of the parameter the side is made for, where its extremes are sought on a curve that does not
 * close.
 */
class ChordSide internal constructor(
    val contact: Curve,
    val other: Curve,
    val pole: Curve,
    val poleInside: Boolean,
    val lift: Double,
    val over: ClosedFloatingPointRange<Double>,
) : Curve {
    override val period: Double? get() = contact.period

    private val sense: Double get() = if (poleInside) 1.0 else -1.0

    /** From the pole to the chord's middle, turned out of the body: not of unit length. */
    private fun away(t: Double): Vec3 = ((contact.point(t) + other.point(t)) * HALF - pole.point(t)) * sense

    override fun point(t: Double): Vec3 = contact.point(t) + away(t).normalized() * lift

    /** The contact's rate, and the unit direction's: the rate of [away] less its share along the direction, over its length. */
    override fun derivative(t: Double): Vec3 {
        val away = away(t)
        val way = away.normalized()
        val moving = contact.derivative(t)
        val rate = ((moving + other.derivative(t)) * HALF - pole.derivative(t)) * sense
        return moving + (rate - way * (way dot rate)) * (lift / away.length)
    }

    /**
     * From the pole's nearest parameter, steps on the distance to [p] along the tangent, held to its stretch and a
     * quarter of it on past either end: further on the contacts may not be there, as a chamfer's cut past where its
     * distance fits on the face. The first step is Gauss–Newton's; each after it takes the slope of the tangent's share
     * of the miss from the last two steps, which counts how the side bends towards [p] or away: Gauss–Newton's alone
     * closes in by a share a step as large as the miss over the side's radius of bending, and a point a chamfer's
     * width off took twenty steps, each a search for both contacts.
     */
    override fun parameter(p: Vec3): Double {
        var t = roughParameter(p)
        var last: Pair<Double, Double>? = null
        var steps = 0
        while (steps++ < STEPS) {
            val tangent = derivative(t)
            val speed = tangent dot tangent
            if (speed == 0.0) break
            val share = (p - point(t)) dot tangent
            val slope = last?.let { (before, was) -> (was - share) / (t - before) }?.takeIf { it.isFinite() && it > 0.0 } ?: speed
            val next = held(t + share / slope)
            val moved = abs(next - t) * sqrt(speed)
            last = t to share
            t = next
            if (moved <= SETTLED * (1.0 + p.largestComponent)) break
        }
        return period?.let { wrapped(t, 0.0, it) } ?: t
    }

    /** Where [parameter]'s search starts: the pole's nearest parameter, held to the side's stretch. */
    internal fun roughParameter(p: Vec3): Double = held(pole.parameter(p))

    /** [t] brought round a closed curve's turn to the side nearer its stretch, then held within a quarter of it past either end. */
    private fun held(t: Double): Double {
        val reach = (over.endInclusive - over.start) * HELD_REACH
        val near = period?.let { wrapped(t, (over.start + over.endInclusive) / 2 - it / 2, it) } ?: t
        return near.coerceIn(over.start - reach, over.endInclusive + reach)
    }

    override fun transformed(transform: Transform) =
        ChordSide(contact.transformed(transform), other.transformed(transform), pole.transformed(transform), poleInside, lift, over)

    /** Over its own stretch, or a whole turn where it closes. */
    override fun extremes(axis: Vec3): List<Double> = extremesOver(axis, period?.let { 0.0..it } ?: over)

    override fun extremes(axis: Vec3, from: Double, to: Double): List<Double> =
        if (from < to) extremesOver(axis, from..to).filter { it > from && it < to } else super.extremes(axis, from, to)

    /** Those along each of [axes], as an edge's box asks: the tangent at each place sampled measured once for all. */
    override fun extremes(axes: List<Vec3>, from: Double, to: Double): List<Double> = if (from < to) {
        sampledExtremes(axes, from..to, EXTREME_SAMPLES, ::derivative).flatMap { along -> along.filter { it > from && it < to } }
    } else {
        super.extremes(axes, from, to)
    }

    /** Where the tangent's share along [axis] changes sign, bracketed between evenly spread parameters of [range]. */
    private fun extremesOver(axis: Vec3, range: ClosedFloatingPointRange<Double>): List<Double> =
        sampledExtremes(listOf(axis), range, EXTREME_SAMPLES, ::derivative).single()

    /** How far its parameter runs over a whole turn where it closes, else over its stretch: what its chords are counted against. */
    internal val reach: Double get() = period ?: (over.endInclusive - over.start)

    /** Grown by [by], running by its curves' parameter as that grows; null where they would no longer run together. */
    internal fun grown(by: Similarity): GrownCurve? {
        val (grownContact, grownOther, grownPole) = listOf(contact, other, pole).map { by.curve(it) ?: return null }
        if (grownOther.rate != grownContact.rate || grownPole.rate != grownContact.rate) return null
        val rate = grownContact.rate
        return GrownCurve(
            ChordSide(
                grownContact.curve,
                grownOther.curve,
                grownPole.curve,
                poleInside,
                by.length(lift),
                over.start * rate..over.endInclusive * rate,
            ),
            rate,
        )
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is ChordSide && poleInside == other.poleInside && abs(lift - other.lift) <= tolerance.linear &&
                contact.coincidesWith(other.contact, tolerance) && this.other.coincidesWith(other.other, tolerance) &&
                pole.coincidesWith(other.pole, tolerance)
            )

    override fun toString(): String = "ChordSide($lift off $contact)"

    private companion object {
        const val HALF = 0.5
        const val STEPS = 40
        const val SETTLED = 1e-12
        const val EXTREME_SAMPLES = 128
        const val HELD_REACH = 0.25
    }
}

/**
 * This side as the simplest curve it is: a line where the contacts and the pole are parallel lines run alike, as along
 * a straight edge between flat faces, where the side's way is the same all along.
 */
internal fun ChordSide.plainest(): Curve {
    val direction = (contact as? Line)?.direction ?: return this
    val parallel = listOf(other, pole).all { it is Line && it.direction == direction }
    return if (parallel) Line(point(0.0), direction) else this
}
