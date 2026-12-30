package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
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

    override fun point(t: Double): Vec3 {
        val c = cos(t)
        val s = sin(t)
        val r = radiusAt(t)
        val h = height + heightRate * t
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        val z = frame.z
        return Vec3(
            o.x + (x.x * c + y.x * s) * r + z.x * h,
            o.y + (x.y * c + y.y * s) * r + z.y * h,
            o.z + (x.z * c + y.z * s) * r + z.z * h,
        )
    }

    override fun derivative(t: Double): Vec3 {
        val c = cos(t)
        val s = sin(t)
        val r = radiusAt(t)
        val x = frame.x
        val y = frame.y
        val z = frame.z
        val ox = x.x * c + y.x * s
        val oy = x.y * c + y.y * s
        val oz = x.z * c + y.z * s
        val ax = y.x * c - x.x * s
        val ay = y.y * c - x.y * s
        val az = y.z * c - x.z * s
        return Vec3(
            ox * rhoRate + ax * r + z.x * heightRate,
            oy * rhoRate + ay * r + z.y * heightRate,
            oz * rhoRate + az * r + z.z * heightRate,
        )
    }

    internal fun secondDerivative(t: Double): Vec3 {
        val c = cos(t)
        val s = sin(t)
        val r = radiusAt(t)
        val twoRate = 2 * rhoRate
        val x = frame.x
        val y = frame.y
        val ox = x.x * c + y.x * s
        val oy = x.y * c + y.y * s
        val oz = x.z * c + y.z * s
        val ax = y.x * c - x.x * s
        val ay = y.y * c - x.y * s
        val az = y.z * c - x.z * s
        return Vec3(ax * twoRate - ox * r, ay * twoRate - oy * r, az * twoRate - oz * r)
    }

    /** The angle about the axis within the span's turn, then Newton's method on the foot's square to the tangent. */
    override fun parameter(p: Vec3): Double {
        val o = frame.origin
        val x = frame.x
        val y = frame.y
        val z = frame.z
        val dx0 = p.x - o.x
        val dy0 = p.y - o.y
        val dz0 = p.z - o.z
        val middle = (span.start + span.endInclusive) / 2
        val alongX = dx0 * x.x + dy0 * x.y + dz0 * x.z
        val alongY = dx0 * y.x + dy0 * y.y + dz0 * y.z
        var t = middle + wrapped(atan2(alongY, alongX) - middle, -PI, TWO_PI)
        val twoRate = 2 * rhoRate
        repeat(NEAREST_STEPS) {
            val c = cos(t)
            val s = sin(t)
            val r = radiusAt(t)
            val h = height + heightRate * t
            val ox = x.x * c + y.x * s
            val oy = x.y * c + y.y * s
            val oz = x.z * c + y.z * s
            val ax = y.x * c - x.x * s
            val ay = y.y * c - x.y * s
            val az = y.z * c - x.z * s
            val mx = p.x - (o.x + ox * r + z.x * h)
            val my = p.y - (o.y + oy * r + z.y * h)
            val mz = p.z - (o.z + oz * r + z.z * h)
            val vx = ox * rhoRate + ax * r + z.x * heightRate
            val vy = oy * rhoRate + ay * r + z.y * heightRate
            val vz = oz * rhoRate + az * r + z.z * heightRate
            val sdx = ax * twoRate - ox * r
            val sdy = ay * twoRate - oy * r
            val sdz = az * twoRate - oz * r
            val num = mx * vx + my * vy + mz * vz
            val den = (vx * vx + vy * vy + vz * vz) - (mx * sdx + my * sdy + mz * sdz)
            t += num / den
        }
        return t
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
        val ra = abs(radiusAt(a))
        val rb = abs(radiusAt(b))
        val narrowest = minOf(ra, rb)
        val widest = maxOf(ra, rb)
        return sqrt(widest * widest + (2 * rhoRate) * (2 * rhoRate)) * abs(b - a) /
            sqrt(rhoRate * rhoRate + narrowest * narrowest + heightRate * heightRate)
    }

    /** Where the tangent's share along [axis] changes sign, isolated over pieces of the span, each part the search halves bounded on its own. */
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

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean {
        if (other === this) return true
        if (other !is ConicalSpiral) return false
        val mid = (span.start + span.endInclusive) / 2
        return other.point(span.start).distanceTo(point(span.start)) <= tolerance.linear &&
            other.point(span.endInclusive).distanceTo(point(span.endInclusive)) <= tolerance.linear &&
            other.point(mid).distanceTo(point(mid)) <= tolerance.linear
    }

    override fun toString(): String = "ConicalSpiral($rho + ${rhoRate}θ out, $height + ${heightRate}θ up)"

    private companion object {
        const val NEAREST_STEPS = 6
        const val PIECES = 16
    }
}
