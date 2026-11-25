package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A spiral on a cone round [frame]'s z axis: at angle θ about it from its x axis, the point [rho] + [rhoRate]·θ out
 * from the axis and [height] + [heightRate]·θ along it. The centres of balls whose radius runs linearly round a square
 * rim keep to one. The parameter is the angle, over [span].
 */
class ConicalSpiral internal constructor(
    val frame: Frame,
    val rho: Double,
    val rhoRate: Double,
    val height: Double,
    val heightRate: Double,
    val span: ClosedFloatingPointRange<Double>,
) : Curve {
    init {
        if (radiusAt(span.start) <= 0.0 || radiusAt(span.endInclusive) <= 0.0) {
            fail(FailureKind.INVALID_INPUT, "a spiral of centres reaches its axis", listOf(frame.origin))
        }
    }

    override val period: Double? get() = null

    private fun radiusAt(t: Double) = rho + rhoRate * t

    private fun outward(t: Double): Vec3 = frame.x * cos(t) + frame.y * sin(t)

    private fun around(t: Double): Vec3 = frame.y * cos(t) - frame.x * sin(t)

    override fun point(t: Double): Vec3 = frame.origin + outward(t) * radiusAt(t) + frame.z * (height + heightRate * t)

    override fun derivative(t: Double): Vec3 = outward(t) * rhoRate + around(t) * radiusAt(t) + frame.z * heightRate

    internal fun secondDerivative(t: Double): Vec3 = around(t) * (2 * rhoRate) - outward(t) * radiusAt(t)

    /** The angle about the axis within the span's turn, then Newton's method on the foot's square to the tangent. */
    override fun parameter(p: Vec3): Double {
        val offset = p - frame.origin
        val middle = (span.start + span.endInclusive) / 2
        val angle = middle + wrapped(atan2(offset dot frame.y, offset dot frame.x) - middle, -kotlin.math.PI, TWO_PI)
        return (0 until NEAREST_STEPS).fold(angle) { t, _ ->
            val miss = p - point(t)
            val velocity = derivative(t)
            t + (miss dot velocity) / ((velocity dot velocity) - (miss dot secondDerivative(t)))
        }
    }

    // A reflection turns the frame's z round, so the heights along it change sign.
    override fun transformed(transform: Transform) = if (transform.reflects) {
        ConicalSpiral(frame.transformed(transform), rho, rhoRate, -height, -heightRate, span)
    } else {
        ConicalSpiral(frame.transformed(transform), rho, rhoRate, height, heightRate, span)
    }

    /** A bound on the curvature over the span: the acceleration's largest length over the speed's least, squared. */
    internal val curvatureBound: Double get() {
        val widest = max(abs(radiusAt(span.start)), abs(radiusAt(span.endInclusive)))
        val narrowest = minOf(abs(radiusAt(span.start)), abs(radiusAt(span.endInclusive)))
        return sqrt(widest * widest + 4 * rhoRate * rhoRate) / (rhoRate * rhoRate + narrowest * narrowest + heightRate * heightRate)
    }

    /**
     * A bound on how far the tangent turns over the angles from [a] to [b]: the acceleration's largest length over the
     * speed's least, both from the radius, which runs one way along, times the angle.
     */
    internal fun turnOver(a: Double, b: Double): Double {
        val (narrowest, widest) = listOf(abs(radiusAt(a)), abs(radiusAt(b))).let { it.min() to it.max() }
        return sqrt(widest * widest + (2 * rhoRate) * (2 * rhoRate)) * abs(b - a) /
            sqrt(rhoRate * rhoRate + narrowest * narrowest + heightRate * heightRate)
    }

    /** Where the tangent's share along [axis] changes sign, isolated over pieces of the span, each part the search halves bounded on its own. */
    override fun extremes(axis: Vec3): List<Double> {
        val step = (span.endInclusive - span.start) / PIECES
        val rate = { t: Double -> derivative(t).normalized() dot axis }
        return (0 until PIECES).flatMap { index ->
            val (from, to) = span.start + step * index to span.start + step * (index + 1)
            rootsOfRate(from to rate(from), to to rate(to), turnOver(from, to), turn = ::turnOver, rate = rate)
        }
    }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is ConicalSpiral &&
                listOf(span.start, span.endInclusive).all { other.point(it).distanceTo(point(it)) <= tolerance.linear } &&
                other.point((span.start + span.endInclusive) / 2).distanceTo(point((span.start + span.endInclusive) / 2)) <=
                tolerance.linear
            )

    override fun toString(): String = "ConicalSpiral($rho + ${rhoRate}θ out, $height + ${heightRate}θ up)"

    private companion object {
        const val NEAREST_STEPS = 6
        const val PIECES = 16
    }
}
