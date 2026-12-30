package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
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
    fun keepsCirclesApart(unit: Double, allRound: Boolean = false): Boolean {
        val factor = if (allRound) SQRT2 + 1 else SQRT2 - 1
        val spare = if (allRound) ROUND_SPARE else SPARE
        val unitSq = unit * unit
        for (k in 0..REGULARITY_SAMPLES) {
            val t = start + length * k / REGULARITY_SAMPLES
            val r = rate(t) / unit
            val b = bend(t) / unitSq
            if (!(value(t) * abs(b) * factor < (1 + r * r) * spare)) return false
        }
        return true
    }

    /** The most its rate's and its bend's sizes are over the parameters from [a] to [b]: at an end, or where either turns. */
    fun rateMost(a: Double, b: Double): Double = most(a, b, RATE_TURNS) { abs(rate(it)) }

    fun bendMost(a: Double, b: Double): Double = most(a, b, BEND_TURNS) { abs(bend(it)) }

    private inline fun most(a: Double, b: Double, turns: DoubleArray, size: (Double) -> Double): Double {
        val xa = x(a)
        val xb = x(b)
        val low = minOf(xa, xb)
        val high = maxOf(xa, xb)
        var best = maxOf(size(a), size(b))
        for (i in turns.indices) {
            val turn = turns[i]
            if (turn > low && turn < high) best = maxOf(best, size(start + length * turn))
        }
        return best
    }

    /** The largest the size is anywhere, the least, and a bound on its rate. */
    val largest: Double get() = max(from, to)
    val smallest: Double get() = minOf(from, to)
    val rateBound: Double get() = abs((to - from) / length) * STEEPEST

    private companion object {
        const val SIX = 6.0
        const val TEN = 10.0
        const val FIFTEEN = 15.0
        const val THIRTY = 30.0
        const val SIXTY = 60.0

        /** The smootherstep's greatest rate, 15/8 at its middle. */
        const val STEEPEST = 1.875

        /** Where the rate's size is greatest, its middle, and where the bend's is, (3 ∓ √3)/6, as shares of the easing. */
        val RATE_TURNS = doubleArrayOf(0.5)
        val BEND_TURNS = doubleArrayOf((3 - sqrt(3.0)) / 6, (3 + sqrt(3.0)) / 6)

        const val REGULARITY_SAMPLES = 400
        const val SQRT2 = 1.4142135623730951
        const val SPARE = 0.95

        /** All round, more to spare: far round from the blend the canal bends sharply as its circles come near crossing. */
        const val ROUND_SPARE = 0.6
    }
}

/**
 * How far a ball's centre lies along [across], square to the line it rolls along, where one face it touches is a plane
 * and the other a cylinder about an axis along that line: the ball touches the plane at its radius s off it and the
 * cylinder where its centre lies its own radius s further out from, or in towards, the axis than the cylinder's radius.
 * With [reach] the line's offset from the axis along [across] and [pull] its offset along the plane's normal less the
 * cylinder's radius (taken in towards the axis where the ball lies inside the cylinder), the centre lies
 * `−reach + sign(reach)·√(reach² − 2·pull·s)` along [across]: nothing at no radius, and the root of the quadratic the two
 * touches give that runs on from there.
 */
data class Bow(val across: Vec3, val reach: Double, val pull: Double) {
    private val sign = if (reach < 0.0) -1.0 else 1.0

    private fun root(s: Double): Double = sqrt(reach * reach - 2 * pull * s)

    fun at(s: Double): Double = sign * root(s) - reach

    fun rate(s: Double): Double = -sign * pull / root(s)

    fun bend(s: Double): Double = root(s).let { -sign * pull * pull / (it * it * it) }

    /** Whether a ball of every size from [low] to [high] touches both faces: the root stays real. */
    fun holds(low: Double, high: Double): Boolean = minOf(reach * reach - 2 * pull * low, reach * reach - 2 * pull * high) > 0.0

    /** The rate's and the bend's sizes, greatest at one end of the sizes from [low] to [high], as the root runs one way. */
    fun rateMost(low: Double, high: Double): Double = maxOf(abs(rate(low)), abs(rate(high)))

    fun bendMost(low: Double, high: Double): Double = maxOf(abs(bend(low)), abs(bend(high)))
}

/**
 * The centres of balls rolling between two faces as their radius eases along [base], a line or a circle: at each of its
 * parameters, the base's point moved by the radius [size] times the offset that one unit of radius moves the centre,
 * [lift] plus, round a circle, [spread] times the direction out from its centre, and along a line beside a cylinder, its
 * [bow] at that radius. A fillet's corner where its radius eases down to a smaller round's runs on one. The parameter is
 * the base's, over [span].
 */
class EasedSpine internal constructor(
    val base: Curve,
    val lift: Vec3,
    val spread: Double,
    val size: Easing,
    val span: ClosedFloatingPointRange<Double>,
    val bow: Bow? = null,
) : Curve {
    private val circle = base as? Circle

    init {
        require(base is Line || base is Circle) { "an eased spine runs along a line or a circle" }
        require(bow == null || base is Line) { "an eased spine bows only along a line" }
    }

    private fun bowAt(t: Double): Vec3 = bow?.let { it.across * it.at(size.value(t)) } ?: Vec3.ZERO

    private fun bowRate(t: Double): Double = bow?.rate(size.value(t)) ?: 0.0

    override val period: Double? get() = null

    /** The direction out from the circle's centre at [t], and its rate; nothing along a line. */
    private fun radial(t: Double): Vec3 = circle?.let { (it.point(t) - it.frame.origin) / it.radius } ?: Vec3.ZERO

    private fun around(t: Double): Vec3 = circle?.let { it.derivative(t) / it.radius } ?: Vec3.ZERO

    private fun offset(t: Double): Vec3 = lift + radial(t) * spread

    override fun point(t: Double): Vec3 = base.point(t) + offset(t) * size.value(t) + bowAt(t)

    override fun derivative(t: Double): Vec3 = base.derivative(t) + offsetAlong(t) * size.rate(t) + around(t) * (spread * size.value(t))

    /** How a unit of size moves the centre at [t]: the offset, and along [bow] its rate there. */
    private fun offsetAlong(t: Double): Vec3 = offset(t) + (bow?.across ?: Vec3.ZERO) * bowRate(t)

    internal fun secondDerivative(t: Double): Vec3 {
        val turning = circle?.let { (it.frame.origin - it.point(t)) } ?: Vec3.ZERO
        val bowing = bow?.let { it.across * (it.bend(size.value(t)) * size.rate(t) * size.rate(t)) } ?: Vec3.ZERO
        return turning + offsetAlong(t) * size.bend(t) + bowing + around(t) * (2 * spread * size.rate(t)) -
            radial(t) * (spread * size.value(t))
    }

    /** Along the base from its nearest point, within the span's turn round a circle, then Newton's method on the foot. */
    override fun parameter(p: Vec3): Double {
        val middle = (span.start + span.endInclusive) / 2
        var t = circle?.let { round ->
            val offset = p - round.frame.origin
            middle + wrapped(atan2(offset dot round.frame.y, offset dot round.frame.x) - middle, -PI, TWO_PI)
        } ?: base.parameter(p)
        repeat(NEAREST_STEPS) {
            val miss = p - point(t)
            val velocity = derivative(t)
            val square = velocity dot velocity
            // Far off the spine where it bends, Newton's step may run the wrong way: the plain foot's step is taken there.
            val denom = square - (miss dot secondDerivative(t))
            val curving = if (denom >= square / 2) denom else square
            t += (miss dot velocity) / curving
        }
        return t
    }

    override fun transformed(transform: Transform) = EasedSpine(
        base.transformed(transform),
        transform.direction(lift),
        spread,
        size,
        span,
        bow?.let { it.copy(across = transform.direction(it.across)) },
    )

    private val bowRateMost: Double get() = bow?.rateMost(size.smallest, size.largest) ?: 0.0

    private val offsetLength: Double get() = sqrt((lift dot lift) + spread * spread) + bowRateMost

    internal val greatestSpeed: Double get() {
        val round = circle?.let { it.radius + abs(spread) * size.largest } ?: 1.0
        return sqrt(round * round + (size.rateBound * offsetLength).let { it * it })
    }

    /**
     * A bound on the acceleration's length over the parameters from [a] to [b]. Round a circle the base's own turning and
     * the offset's spread are both along the way out from the centre, so they are taken together, `radius + spread·size`,
     * whose size is greatest at an end, the size running one way along: taken apart they would bound a centre path
     * narrowed to nothing by the radius and the ball together, as where a ball the round's size eases round its end.
     */
    private fun accelerationOver(a: Double, b: Double): Double {
        val round = circle?.let { c ->
            maxOf(abs(c.radius + spread * size.value(a)), abs(c.radius + spread * size.value(b))) + 2 * abs(spread) * size.rateMost(a, b)
        } ?: 0.0
        val bowing = bow?.let { it.bendMost(size.smallest, size.largest) * size.rateMost(a, b).let { rate -> rate * rate } } ?: 0.0
        return round + (lift.length + abs(spread) + bowRateMost) * size.bendMost(a, b) + bowing
    }

    /**
     * Bounds over the parameters from [a] to [b] on how far the tangent turns, the integral of the acceleration over the
     * speed, and on the curvature, the acceleration over the speed squared: the speed is at least its middle's less the
     * acceleration's bound over half the stretch. Where that leaves none, each half is bounded, the turns added and the
     * curvatures the larger, down to [SPEED_HALVINGS] halvings; past those, no bound is known.
     */
    private fun bounded(a: Double, b: Double, halvings: Int = 0): Bound {
        val acceleration = accelerationOver(a, b)
        val least = derivative((a + b) / 2).length - acceleration * abs(b - a) / 2
        return when {
            least > 0.0 -> Bound(acceleration * abs(b - a) / least, acceleration / (least * least))
            halvings == SPEED_HALVINGS -> Bound(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)
            else -> {
                stillWanted()
                val middle = (a + b) / 2
                val (before, after) = bounded(a, middle, halvings + 1) to bounded(middle, b, halvings + 1)
                Bound(before.turn + after.turn, maxOf(before.curvature, after.curvature))
            }
        }
    }

    private class Bound(val turn: Double, val curvature: Double)

    /** A bound on how far the tangent turns over the parameters from [a] to [b]. */
    internal fun turnOver(a: Double, b: Double): Double = bounded(a, b).turn

    /** A bound on the curvature over the parameters from [a] to [b]. */
    internal fun curvatureOver(a: Double, b: Double): Double = bounded(a, b).curvature

    /** A bound on the curvature over the span. */
    internal val curvatureBound: Double by lazy { curvatureOver(span.start, span.endInclusive) }

    /**
     * Where the tangent's share along [axis] changes sign, isolated over pieces of the span, each bounded on how far its
     * tangent turns, and each part of a piece the search halves bounded again on its own.
     */
    override fun extremes(axis: Vec3): List<Double> {
        val step = (span.endInclusive - span.start) / PIECES
        val rate = { t: Double -> derivative(t).normalized() dot axis }
        val found = mutableListOf<Double>()
        var from = span.start
        var rFrom = rate(from)
        for (index in 0 until PIECES) {
            val to = span.start + step * (index + 1)
            val rTo = rate(to)
            found.addAll(rootsOfRate(from to rFrom, to to rTo, turnOver(from, to), turn = ::turnOver, rate = rate))
            from = to
            rFrom = rTo
        }
        return found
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

        /** As many halvings as a stretch may take for its speed to be bounded away from nothing: to a part in four billion. */
        const val SPEED_HALVINGS = 32
    }
}
