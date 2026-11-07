package dittocad.kernel.geometry

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

const val TWO_PI: Double = 2.0 * PI

/** Wraps [value] into the period starting at [from]. */
fun wrapped(value: Double, from: Double, period: Double): Double {
    val turns = kotlin.math.floor((value - from) / period)
    return value - turns * period
}

/** An unbounded analytic curve. Edges bound one to a parameter span. */
sealed interface Curve {
    /** The parameter span after which the curve repeats, or null for a curve that never closes. */
    val period: Double?

    fun point(t: Double): Vec3

    fun derivative(t: Double): Vec3

    /** The parameter of the point on the curve nearest [p]; for a periodic curve, within one period from zero. */
    fun parameter(p: Vec3): Double

    fun transformed(transform: Transform): Curve

    /** Parameters within one period from zero where the height along [axis] has a local extreme. */
    fun extremes(axis: Vec3): List<Double>

    /** Whether this curve and [other] are the same point set, within [tolerance]. */
    fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean
}

/** A straight line parameterised by distance along a unit [direction]. */
data class Line(val origin: Vec3, val direction: Vec3) : Curve {
    override val period: Double? get() = null

    override fun point(t: Double): Vec3 = origin + direction * t

    override fun derivative(t: Double): Vec3 = direction

    override fun parameter(p: Vec3): Double = (p - origin) dot direction

    override fun transformed(transform: Transform) = Line(transform.point(origin), transform.direction(direction))

    override fun extremes(axis: Vec3): List<Double> = emptyList()

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is Line &&
        (direction cross other.direction).length <= tolerance.angular &&
        point(parameter(other.origin)).distanceTo(other.origin) <= tolerance.linear
}

/** A circle in the plane of [frame]'s x and y axes, around its origin, running counterclockwise about its z axis. */
data class Circle(val frame: Frame, val radius: Double) : Curve {
    override val period: Double get() = TWO_PI

    override fun point(t: Double): Vec3 = frame.origin + (frame.x * cos(t) + frame.y * sin(t)) * radius

    override fun derivative(t: Double): Vec3 = (frame.y * cos(t) - frame.x * sin(t)) * radius

    override fun parameter(p: Vec3): Double {
        val offset = p - frame.origin
        return wrapped(atan2(offset dot frame.y, offset dot frame.x), 0.0, TWO_PI)
    }

    override fun transformed(transform: Transform) = Circle(frame.transformed(transform), radius)

    override fun extremes(axis: Vec3): List<Double> = harmonicExtremes(frame.x dot axis, frame.y dot axis)

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is Circle &&
        kotlin.math.abs(radius - other.radius) <= tolerance.linear &&
        frame.origin.distanceTo(other.frame.origin) <= tolerance.linear &&
        (frame.z cross other.frame.z).length <= tolerance.angular
}

/** An ellipse in the plane of [frame]'s x and y axes, [major] along x and [minor] along y. */
data class Ellipse(val frame: Frame, val major: Double, val minor: Double) : Curve {
    override val period: Double get() = TWO_PI

    override fun point(t: Double): Vec3 = frame.origin + frame.x * (major * cos(t)) + frame.y * (minor * sin(t))

    override fun derivative(t: Double): Vec3 = frame.y * (minor * cos(t)) - frame.x * (major * sin(t))

    override fun parameter(p: Vec3): Double {
        val offset = p - frame.origin
        var t = atan2((offset dot frame.y) / minor, (offset dot frame.x) / major)
        repeat(NEAREST_POINT_STEPS) {
            val tangent = derivative(t)
            val curvatureTerm = point(t) - frame.origin
            val gradient = (point(t) - p) dot tangent
            val slope = (tangent dot tangent) - ((point(t) - p) dot curvatureTerm)
            if (slope > 0.0) t -= gradient / slope
        }
        return wrapped(t, 0.0, TWO_PI)
    }

    override fun transformed(transform: Transform) = Ellipse(frame.transformed(transform), major, minor)

    override fun extremes(axis: Vec3): List<Double> = harmonicExtremes(
        major * (frame.x dot axis),
        minor * (frame.y dot axis),
    )

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other is Ellipse &&
        kotlin.math.abs(major - other.major) <= tolerance.linear &&
        kotlin.math.abs(minor - other.minor) <= tolerance.linear &&
        frame.origin.distanceTo(other.frame.origin) <= tolerance.linear &&
        (frame.z cross other.frame.z).length <= tolerance.angular &&
        (frame.x cross other.frame.x).length <= tolerance.angular

    private companion object {
        const val NEAREST_POINT_STEPS = 6
    }
}

/** The extremes of `a cos t + b sin t` within one period. */
private fun harmonicExtremes(a: Double, b: Double): List<Double> {
    if (a == 0.0 && b == 0.0) return emptyList()
    val first = wrapped(atan2(b, a), 0.0, PI)
    return listOf(first, first + PI)
}
