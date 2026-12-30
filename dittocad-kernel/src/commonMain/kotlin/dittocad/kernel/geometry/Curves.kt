package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

const val TWO_PI: Double = 2.0 * PI

/** Wraps [value] into the period starting at [from]. */
fun wrapped(value: Double, from: Double, period: Double): Double {
    val turns = floor((value - from) / period)
    return value - turns * period
}

/** An unbounded analytic curve. Edges bound one to a parameter span. */
sealed interface Curve {
    /** The parameter span after which the curve repeats, or null for a curve that never closes. */
    val period: Double?

    fun point(t: Double): Vec3

    /**
     * The point at [t] written into [into], its x, y and z: what [point] gives, with no point made where the curve is a
     * line or a conic, for a search that asks a point of it at each step only to measure it.
     */
    fun pointInto(t: Double, into: DoubleArray) {
        val at = point(t)
        into[0] = at.x
        into[1] = at.y
        into[2] = at.z
    }

    fun derivative(t: Double): Vec3

    /** The parameter of the point on the curve nearest [p]; for a periodic curve, within one period from zero. */
    fun parameter(p: Vec3): Double

    fun transformed(transform: Transform): Curve

    /** Parameters within one period from zero where the height along [axis] has a local extreme. */
    fun extremes(axis: Vec3): List<Double>

    /**
     * Those of them strictly between [from] and [to], moved by whole periods onto that stretch: a curve that works for
     * each stretch it is asked about looks only there.
     */
    fun extremes(axis: Vec3, from: Double, to: Double): List<Double> =
        extremes(axis).map { t -> period?.let { wrapped(t, from, it) } ?: t }.filter { it > from && it < to }.sorted()

    /** Those along each of [axes], all together: a curve whose tangent is dear measures each one once for all of them. */
    fun extremes(axes: List<Vec3>, from: Double, to: Double): List<Double> = axes.flatMap { extremes(it, from, to) }

    /**
     * Places strictly between [from] and [to] among which the curve reaches furthest along each of [axes], either way:
     * of its [extremes] there, at least those that reach further than every other point of the stretch and its ends.
     * The stretch's box is made of them and its ends. Any curve gives all its extremes; one whose tangent is dear may
     * leave out those it proves reach less far than a point of the stretch it has found.
     */
    fun outermost(axes: List<Vec3>, from: Double, to: Double): List<Double> = extremes(axes, from, to)

    /** Whether this curve and [other] are the same point set, within [tolerance]. */
    fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean
}

/** A straight line parameterised by distance along a unit [direction]. */
data class Line(val origin: Vec3, val direction: Vec3) : Curve {
    override val period: Double? get() = null

    // Worked out a coordinate at a time, as origin + direction * t is, with no point made between.
    override fun point(t: Double): Vec3 = at(t, ::Vec3)

    override fun pointInto(t: Double, into: DoubleArray) = at(t) { x, y, z -> into.put(x, y, z) }

    // The point at [t] given to [made] a coordinate at a time, as origin + direction * t works it out.
    private inline fun <R> at(t: Double, made: (Double, Double, Double) -> R): R =
        made(origin.x + direction.x * t, origin.y + direction.y * t, origin.z + direction.z * t)

    override fun derivative(t: Double): Vec3 = direction

    override fun parameter(p: Vec3): Double =
        (p.x - origin.x) * direction.x + (p.y - origin.y) * direction.y + (p.z - origin.z) * direction.z

    override fun transformed(transform: Transform) = Line(transform.point(origin), transform.direction(direction))

    override fun extremes(axis: Vec3): List<Double> = emptyList()

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is Line &&
        (direction cross other.direction).length <= tolerance.angular &&
        point(parameter(other.origin)).distanceTo(other.origin) <= tolerance.linear
}

/** A circle in the plane of [frame]'s x and y axes, around its origin, running counterclockwise about its z axis. */
data class Circle(val frame: Frame, val radius: Double) : Curve {
    override val period: Double get() = TWO_PI

    override fun point(t: Double): Vec3 = at(t, ::Vec3)

    override fun pointInto(t: Double, into: DoubleArray) = at(t) { x, y, z -> into.put(x, y, z) }

    // The point at [t] given to [made] a coordinate at a time, in the order origin + (x cos t + y sin t) r sums it.
    private inline fun <R> at(t: Double, made: (Double, Double, Double) -> R): R {
        val c = cos(t)
        val s = sin(t)
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        return made(o.x + (x.x * c + y.x * s) * radius, o.y + (x.y * c + y.y * s) * radius, o.z + (x.z * c + y.z * s) * radius)
    }

    override fun derivative(t: Double): Vec3 {
        val c = cos(t)
        val s = sin(t)
        val x = frame.x
        val y = frame.y
        return Vec3((y.x * c - x.x * s) * radius, (y.y * c - x.y * s) * radius, (y.z * c - x.z * s) * radius)
    }

    override fun parameter(p: Vec3): Double {
        val ox = p.x - frame.origin.x
        val oy = p.y - frame.origin.y
        val oz = p.z - frame.origin.z
        val alongY = ox * frame.y.x + oy * frame.y.y + oz * frame.y.z
        val alongX = ox * frame.x.x + oy * frame.x.y + oz * frame.x.z
        return wrapped(atan2(alongY, alongX), 0.0, TWO_PI)
    }

    override fun transformed(transform: Transform) = Circle(frame.transformed(transform), radius)

    override fun extremes(axis: Vec3): List<Double> = harmonicExtremes(frame.x dot axis, frame.y dot axis)

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is Circle &&
        abs(radius - other.radius) <= tolerance.linear &&
        frame.origin.distanceTo(other.frame.origin) <= tolerance.linear &&
        (frame.z cross other.frame.z).length <= tolerance.angular
}

/** An ellipse in the plane of [frame]'s x and y axes, [major] along x and [minor] along y. */
data class Ellipse(val frame: Frame, val major: Double, val minor: Double) : Curve {
    override val period: Double get() = TWO_PI

    override fun point(t: Double): Vec3 = at(t, ::Vec3)

    override fun pointInto(t: Double, into: DoubleArray) = at(t) { x, y, z -> into.put(x, y, z) }

    // The point at [t] given to [made] a coordinate at a time, in the order origin + x a cos t + y b sin t sums it.
    private inline fun <R> at(t: Double, made: (Double, Double, Double) -> R): R {
        val a = major * cos(t)
        val b = minor * sin(t)
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        return made(o.x + x.x * a + y.x * b, o.y + x.y * a + y.y * b, o.z + x.z * a + y.z * b)
    }

    override fun derivative(t: Double): Vec3 {
        val b = minor * cos(t)
        val a = major * sin(t)
        val x = frame.x
        val y = frame.y
        return Vec3(y.x * b - x.x * a, y.y * b - x.y * a, y.z * b - x.z * a)
    }

    override fun parameter(p: Vec3): Double {
        val ox = p.x - frame.origin.x
        val oy = p.y - frame.origin.y
        val oz = p.z - frame.origin.z
        // Of a face moved past its own axis, both radii are below nought: its points lie across the centre.
        val x = (ox * frame.x.x + oy * frame.x.y + oz * frame.x.z) * sign(major)
        val y = (ox * frame.y.x + oy * frame.y.y + oz * frame.y.z) * sign(minor)
        val t = nearestInQuarter(abs(x), abs(y))
        val half = if (x < 0.0) PI - t else t
        return wrapped(if (y < 0.0) -half else half, 0.0, TWO_PI)
    }

    /**
     * The parameter nearest ([x], [y]), neither below nought: in its own quarter, where the way to it grows nearer from
     * one end and further from the other. Newton's steps are held between the two, as near the end of a long thin ellipse
     * they swing past it.
     */
    private fun nearestInQuarter(x: Double, y: Double): Double {
        val a = abs(major)
        val b = abs(minor)
        var low = 0.0
        var high = PI / 2
        var t = atan2(y / b, x / a)
        while (true) {
            val c = cos(t)
            val s = sin(t)
            val dx = a * c - x
            val dy = b * s - y
            val gradient = dy * b * c - dx * a * s
            val slope = a * a * s * s + b * b * c * c - dx * a * c - dy * b * s
            if (gradient > 0.0) high = t else low = t
            val stepped = if (slope > 0.0) t - gradient / slope else high
            if (stepped == t) return t
            val next = if (stepped > low && stepped < high) stepped else (low + high) / 2
            // Not strictly between the two: the bracket is as narrow as numbers go, or the point asked lies at no finite
            // place, as an unbounded line's end does, and none of the ellipse is nearest it.
            if (!(next > low && next < high)) return t
            t = next
        }
    }

    override fun transformed(transform: Transform) = Ellipse(frame.transformed(transform), major, minor)

    override fun extremes(axis: Vec3): List<Double> = harmonicExtremes(
        major * (frame.x dot axis),
        minor * (frame.y dot axis),
    )

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is Ellipse &&
        abs(major - other.major) <= tolerance.linear &&
        abs(minor - other.minor) <= tolerance.linear &&
        frame.origin.distanceTo(other.frame.origin) <= tolerance.linear &&
        (frame.z cross other.frame.z).length <= tolerance.angular &&
        (frame.x cross other.frame.x).length <= tolerance.angular
}

/** The extremes of `a cos t + b sin t` within one period. */
private fun harmonicExtremes(a: Double, b: Double): List<Double> {
    if (a == 0.0 && b == 0.0) return emptyList()
    val first = wrapped(atan2(b, a), 0.0, PI)
    return listOf(first, first + PI)
}

/**
 * Where a plane along a torus's axis, touching it on its inner equator, cuts it: an arc from the touching point at t = π,
 * t the tube's angle, with [up] along the axis, [toward] the plane and [along] the plane's direction across the axis.
 */
data class TorusSection(val origin: Vec3, val up: Vec3, val toward: Vec3, val along: Vec3, val major: Double, val minor: Double) : Curve {
    override val period: Double? get() = null

    private fun spread(t: Double) = 2.0 * minor * (2.0 * major - minor + minor * cos(t))

    private fun across(t: Double) = -cos(t / 2) * sqrt(spread(t))

    override fun point(t: Double): Vec3 = at(t, ::Vec3)

    override fun pointInto(t: Double, into: DoubleArray) = at(t) { x, y, z -> into.put(x, y, z) }

    private inline fun <R> at(t: Double, made: (Double, Double, Double) -> R): R {
        val h = minor * sin(t)
        val inPlane = major - minor
        val side = across(t)
        return made(
            origin.x + up.x * h + toward.x * inPlane + along.x * side,
            origin.y + up.y * h + toward.y * inPlane + along.y * side,
            origin.z + up.z * h + toward.z * inPlane + along.z * side,
        )
    }

    override fun derivative(t: Double): Vec3 {
        val root = sqrt(spread(t))
        val upScale = minor * cos(t)
        val alongScale = sin(t / 2) * root / 2 + cos(t / 2) * minor * minor * sin(t) / root
        return Vec3(up.x * upScale + along.x * alongScale, up.y * upScale + along.y * alongScale, up.z * upScale + along.z * alongScale)
    }

    /** The second derivative, differentiating [derivative] term by term. */
    internal fun secondDerivative(t: Double): Vec3 {
        val root = sqrt(spread(t))
        val squared = minor * minor
        val upScale = -minor * sin(t)
        val across = cos(t / 2) * root / QUARTER_TURNS - sin(t / 2) * squared * sin(t) / root +
            cos(t / 2) * squared * cos(t) / root + cos(t / 2) * squared * squared * sin(t) * sin(t) / (root * root * root)
        return Vec3(up.x * upScale + along.x * across, up.y * upScale + along.y * across, up.z * upScale + along.z * across)
    }

    override fun parameter(p: Vec3): Double {
        val ox = p.x - origin.x
        val oy = p.y - origin.y
        val oz = p.z - origin.z
        val height = ox * up.x + oy * up.y + oz * up.z
        val rx = ox - up.x * height
        val ry = oy - up.y * height
        val rz = oz - up.z * height
        return wrapped(atan2(height, sqrt(rx * rx + ry * ry + rz * rz) - major), PI / 2, TWO_PI)
    }

    override fun transformed(transform: Transform) = TorusSection(
        transform.point(origin),
        transform.direction(up),
        transform.direction(toward),
        transform.direction(along),
        major,
        minor,
    )

    override fun extremes(axis: Vec3): List<Double> {
        val rate = OfNumber { t -> derivative(t) dot axis }
        val found = ArrayList<Double>()
        var a = PI / 2
        var ra = rate(a)
        for (i in 1..EXTREME_SAMPLES) {
            val b = PI / 2 + TWO_PI * i / EXTREME_SAMPLES
            val rb = rate(b)
            if (ra * rb < 0.0) found += monotoneRoot(rate, a, b, ra, rb)
            a = b
            ra = rb
        }
        return found
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is TorusSection &&
        origin.distanceTo(other.origin) <= tolerance.linear &&
        abs(major - other.major) <= tolerance.linear &&
        abs(minor - other.minor) <= tolerance.linear &&
        (up - other.up).length <= tolerance.angular &&
        (toward - other.toward).length <= tolerance.angular &&
        (along - other.along).length <= tolerance.angular

    private companion object {
        const val EXTREME_SAMPLES = 64
        const val QUARTER_TURNS = 4.0
    }
}

/** Writes [x], [y] and [z] in as a point's coordinates. */
internal fun DoubleArray.put(x: Double, y: Double, z: Double) {
    this[0] = x
    this[1] = y
    this[2] = z
}

/** [curve] run the other way, its parameter negated: a line, a circle or an ellipse; null for any other. */
internal fun runBack(curve: Curve): Curve? = when (curve) {
    is Line -> Line(curve.origin, -curve.direction)
    is Circle -> Circle(Frame(curve.frame.origin, curve.frame.x, -curve.frame.y), curve.radius)
    is Ellipse -> Ellipse(Frame(curve.frame.origin, curve.frame.x, -curve.frame.y), curve.major, curve.minor)
    else -> null
}
