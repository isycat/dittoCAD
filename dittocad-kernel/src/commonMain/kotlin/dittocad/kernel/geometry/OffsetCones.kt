package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.hypot
import kotlin.math.sinh
import kotlin.math.sqrt

internal fun offsetCones(a: Surface, b: Surface, tolerance: Tolerance, region: Aabb?): SurfaceIntersection? {
    if (a !is Cone || b !is Cone || region == null) return null
    val angular = minOf(tolerance.angular, Tolerance.DEFAULT.angular)
    if (abs(a.frame.z dot b.frame.z) > angular || abs(abs(a.slope * b.slope) - 1.0) > angular) return null
    val first = ConeEnd(a)
    val second = ConeEnd(b)
    val across = first.axis cross second.axis
    val between = first.apex - second.apex
    val skew = abs(between dot across)
    val left = (between dot first.axis) * first.cosine
    val right = -(between dot second.axis) * second.cosine
    val reach = maxOf(region.center.distanceTo(first.apex), region.center.distanceTo(second.apex)) + region.size.length
    val error = skew + reach * (abs(first.axis dot second.axis) + abs(first.cosine - second.sine) + abs(first.sine - second.cosine))
    val accurate = error <= minOf(tolerance.linear, Tolerance.DEFAULT.linear)
    if (!accurate || minOf(left, right) <= 0.0 || abs(left - right) <= tolerance.linear + error) {
        return null
    }
    val pair = if (left < right) OffsetPair(first, second, left, right) else OffsetPair(second, first, right, left)
    return pair.curve(a, b, region, tolerance)
}

private class ConeEnd(cone: Cone) {
    val axis = if (cone.slope > 0.0) -cone.frame.z else cone.frame.z
    val apex = cone.frame.origin - cone.frame.z * (cone.radius / cone.slope)
    val sine = 1.0 / hypot(1.0, cone.slope)
    val cosine = abs(cone.slope) * sine
}

private class OffsetPair(first: ConeEnd, second: ConeEnd, private val low: Double, private val high: Double) {
    private val z = first.axis
    private val x = second.axis
    private val y = (z cross x).normalized()
    private val origin = first.apex - z * (low / first.cosine)
    private val s = first.sine
    private val c = first.cosine
    private val gap = high - low
    private val scale = sqrt(gap)

    fun curve(a: Cone, b: Cone, region: Aabb, tolerance: Tolerance): SurfaceIntersection? {
        val reach = low - ((region.center - origin) dot (x * s + z * c)) + region.size.length / 2.0 + tolerance.linear
        if (reach <= 0.0) return null
        val limit = asinh(sqrt(reach) / scale)
        return outcomeOf {
            val trace = Meeting(a, b).trace(-limit..limit, false, ::point)
            SurfaceIntersection.Curves(listOf(IntersectionCurve(a, b, trace)))
        }.orNull()
    }

    // With t = low - s*x - c*z and u = t + gap, both sheets give y² = t(t + 2sx)/s² = u(u + 2cz)/c².
    private fun point(parameter: Double): Vec3 {
        val root = scale * sinh(parameter)
        val t = root * root
        val u = t + gap
        val denominator = t + s * s * gap
        val alongX = (s * s * (2.0 * low * u + gap * gap) - t * t) / (2.0 * s * denominator)
        val alongZ = (c * c * (2.0 * high * t + gap * gap) - u * u) / (2.0 * c * denominator)
        val across = root * sqrt(u * (low + high) / denominator)
        return origin + x * alongX + z * alongZ + y * across
    }
}
