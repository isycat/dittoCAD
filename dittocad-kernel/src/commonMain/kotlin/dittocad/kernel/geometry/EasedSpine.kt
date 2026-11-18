package dittocad.kernel.geometry

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A size that eases from [from] at [start] to [to] at [end] along a parameter, and holds each beyond: the quintic
 * smootherstep, whose rate and bend are nothing at both ends, so what it sizes runs on from what holds either side of
 * it with no turn and no change of bend. [start] may lie past [end]: the size then eases the other way along.
 */
data class Easing(val from: Double, val to: Double, val start: Double, val end: Double) {
    private val length = end - start

    private fun x(t: Double) = ((t - start) / length).coerceIn(0.0, 1.0)

    fun value(t: Double): Double = x(t).let { x -> from + (to - from) * x * x * x * (x * (x * SIX - FIFTEEN) + TEN) }

    fun rate(t: Double): Double = x(t).let { x -> (to - from) / length * THIRTY * x * x * (1 - x) * (1 - x) }

    fun bend(t: Double): Double = x(t).let { x -> (to - from) / (length * length) * SIXTY * x * (1 - x) * (1 - 2 * x) }

    /**
     * Whether balls of this size, rolling along a straight edge between faces square to each other, sweep a canal whose
     * circles keep apart where the blend lies: the next ball's circle stays clear of this one's there while the size
     * times its bend, times √2 − 1, is less than one and the rate squared, which is checked through the easing with a
     * twentieth to spare. Far round from the blend, where the centres, lifted √2 times the size off the edge, bend
     * towards as the size does, they keep apart [allRound] only while that holds with √2 + 1, and two fifths to spare:
     * no face lies there, but other surfaces met across the whole canal, as a shell's offsets, find it regular. The rate
     * and bend are along the edge, whose length is [unit] times the parameter: a circle's radius, or one along a line.
     */
    fun keepsCirclesApart(unit: Double, allRound: Boolean = false): Boolean = (0..REGULARITY_SAMPLES).all { k ->
        val t = start + length * k / REGULARITY_SAMPLES
        val (rate, bend) = rate(t) / unit to bend(t) / (unit * unit)
        value(t) * abs(bend) * (if (allRound) SQRT2 + 1 else SQRT2 - 1) < (1 + rate * rate) * (if (allRound) ROUND_SPARE else SPARE)
    }

    /** The largest the size is anywhere, and bounds on its rate and its bend. */
    val largest: Double get() = max(from, to)
    val smallest: Double get() = minOf(from, to)
    val rateBound: Double get() = abs((to - from) / length) * STEEPEST
    val bendBound: Double get() = abs((to - from) / (length * length)) * SHARPEST

    private companion object {
        const val SIX = 6.0
        const val TEN = 10.0
        const val FIFTEEN = 15.0
        const val THIRTY = 30.0
        const val SIXTY = 60.0

        /** The smootherstep's greatest rate, 15/8 at its middle, and its greatest bend, 10/√3, a little over. */
        const val STEEPEST = 1.875
        const val SHARPEST = 5.7736

        const val REGULARITY_SAMPLES = 400
        const val SQRT2 = 1.4142135623730951
        const val SPARE = 0.95

        /** All round, more to spare: far round from the blend the canal bends sharply as its circles come near crossing. */
        const val ROUND_SPARE = 0.6
    }
}

/**
 * The centres of balls rolling between two faces as their radius eases along [base], a line or a circle: at each of its
 * parameters, the base's point moved by the radius [size] times the offset that one unit of radius moves the centre,
 * [lift] plus, round a circle, [spread] times the direction out from its centre. A fillet's corner where its radius
 * eases down to a smaller round's runs on one. The parameter is the base's, over [span].
 */
class EasedSpine internal constructor(
    val base: Curve,
    val lift: Vec3,
    val spread: Double,
    val size: Easing,
    val span: ClosedFloatingPointRange<Double>,
) : Curve {
    private val circle = base as? Circle

    init {
        require(base is Line || base is Circle) { "an eased spine runs along a line or a circle" }
    }

    override val period: Double? get() = null

    /** The direction out from the circle's centre at [t], and its rate; nothing along a line. */
    private fun radial(t: Double): Vec3 = circle?.let { (it.point(t) - it.frame.origin) / it.radius } ?: Vec3.ZERO

    private fun around(t: Double): Vec3 = circle?.let { it.derivative(t) / it.radius } ?: Vec3.ZERO

    private fun offset(t: Double): Vec3 = lift + radial(t) * spread

    override fun point(t: Double): Vec3 = base.point(t) + offset(t) * size.value(t)

    override fun derivative(t: Double): Vec3 = base.derivative(t) + offset(t) * size.rate(t) + around(t) * (spread * size.value(t))

    internal fun secondDerivative(t: Double): Vec3 {
        val turning = circle?.let { (it.frame.origin - it.point(t)) } ?: Vec3.ZERO
        return turning + offset(t) * size.bend(t) + around(t) * (2 * spread * size.rate(t)) - radial(t) * (spread * size.value(t))
    }

    /** Along the base from its nearest point, within the span's turn round a circle, then Newton's method on the foot. */
    override fun parameter(p: Vec3): Double {
        val middle = (span.start + span.endInclusive) / 2
        val first = circle?.let { round ->
            val offset = p - round.frame.origin
            middle + wrapped(atan2(offset dot round.frame.y, offset dot round.frame.x) - middle, -PI, TWO_PI)
        } ?: base.parameter(p)
        return (0 until NEAREST_STEPS).fold(first) { t, _ ->
            val miss = p - point(t)
            val velocity = derivative(t)
            val square = velocity dot velocity
            // Far off the spine where it bends, Newton's step may run the wrong way: the plain foot's step is taken there.
            val curving = (square - (miss dot secondDerivative(t))).takeIf { it >= square / 2 } ?: square
            t + (miss dot velocity) / curving
        }
    }

    override fun transformed(transform: Transform) = EasedSpine(base.transformed(transform), transform.direction(lift), spread, size, span)

    private val offsetLength: Double get() = sqrt((lift dot lift) + spread * spread)

    /**
     * The least speed and the greatest acceleration over the span. Along a line the offset is square to it, so the
     * speed is at least the line's; round a circle the motion round it is square to the offset, at least the radius
     * out to the nearest centre.
     */
    private val leastSpeed: Double get() = circle?.let { minOf(abs(it.radius + spread * size.from), abs(it.radius + spread * size.to)) }
        ?: 1.0

    internal val greatestSpeed: Double get() {
        val round = circle?.let { it.radius + abs(spread) * size.largest } ?: 1.0
        return sqrt(round * round + (size.rateBound * offsetLength).let { it * it })
    }

    private val greatestAcceleration: Double get() =
        (circle?.radius ?: 0.0) + size.bendBound * offsetLength + abs(spread) * (2 * size.rateBound + size.largest)

    /** A bound on the curvature over the span: the greatest acceleration over the least speed, squared. */
    internal val curvatureBound: Double get() = greatestAcceleration / (leastSpeed * leastSpeed)

    /** Where the tangent's share along [axis] changes sign, isolated over pieces of the span whose bend the curvature bounds. */
    override fun extremes(axis: Vec3): List<Double> {
        val step = (span.endInclusive - span.start) / PIECES
        val rate = { t: Double -> derivative(t).normalized() dot axis }
        return (0 until PIECES).flatMap { index ->
            val (from, to) = span.start + step * index to span.start + step * (index + 1)
            rootsOfRate(from to rate(from), to to rate(to), curvatureBound * greatestSpeed * step, rate = rate)
        }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is EasedSpine &&
                listOf(span.start, (span.start + span.endInclusive) / 2, span.endInclusive)
                    .all { other.point(it).distanceTo(point(it)) <= tolerance.linear }
            )

    override fun toString(): String = "EasedSpine($base, ${size.from} to ${size.to})"

    private companion object {
        const val NEAREST_STEPS = 8
        const val PIECES = 16
    }
}
