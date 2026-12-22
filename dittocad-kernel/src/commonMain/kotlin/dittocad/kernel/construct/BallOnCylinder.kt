package dittocad.kernel.construct

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.quadraticRoots
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

// Ball centres tangent to two planes and passing through a fixed point lie on an ellipse.
internal class BallOnCylinder(
    private val ball: Sphere,
    private val a: Vec3,
    private val b: Vec3,
    private val wall: Cylinder,
    private val fit: Tolerance,
) {
    private val original = ball.frame.origin
    private val side = sign(wall.signedDistance(original))
    private val along = (a cross b).normalized()
    private val inward = (a + b) / (1.0 + (a dot b))

    fun radiusAt(point: Vec3): Double? {
        val corner = original + inward * ball.radius
        val projected = corner + along * ((point - corner) dot along)
        val delta = projected - point
        val scale = (inward dot inward) - 1.0
        val middle = (delta dot inward) / scale
        val square = scale * middle * middle - (delta dot delta)
        if (square < 0.0 || middle <= 0.0) return null
        val extent = sqrt(square / scale)
        val centre = projected - inward * middle
        val across = along * sqrt(square)
        return listOf(extent, -extent).flatMap { span ->
            arc(centre, middle, span, across)
        }.filter { onPatch(it, point) }.minByOrNull { abs(it.radius - ball.radius) }?.radius
    }

    private class Contact(val centre: Vec3, val radius: Double)

    private fun arc(centre: Vec3, middle: Double, span: Double, across: Vec3): List<Contact> {
        val axis = wall.frame.z
        val base = (centre - wall.frame.origin) cross axis
        val change = (inward cross axis) * span
        val offset = wall.radius + side * middle
        val rate = side * span
        val start = base - change
        val end = base + change
        val tangent = (across cross axis) * 2.0
        // The half-angle parameter covers one half of the ellipse on [-1, 1].
        val roots = intersections(start, tangent, end, offset + rate, offset - rate)
        return roots.map { t ->
            val shift = span * (1.0 - t * t) / (1.0 + t * t)
            Contact(centre - inward * shift + across * (2.0 * t / (1.0 + t * t)), middle + shift)
        }
    }

    private fun onPatch(hit: Contact, point: Vec3): Boolean {
        val centre = hit.centre
        val radius = hit.radius
        val collapsed = radius <= fit.linear || wall.radius + side * radius <= fit.linear
        if (collapsed || abs(centre.distanceTo(point) - radius) > fit.linear ||
            abs(wall.signedDistance(centre) - side * radius) > fit.linear
        ) {
            return false
        }
        val third = wall.gradient(centre) * -side
        val orientation = sign(along dot (wall.gradient(original) * -side))
        val toPoint = (point - centre) * orientation
        return (along dot third) * orientation > fit.angular &&
            (toPoint dot (b cross third)) >= -fit.linear &&
            (toPoint dot (third cross a)) >= -fit.linear &&
            (toPoint dot (a cross b)) >= -fit.linear
    }

    private fun intersections(start: Vec3, tangent: Vec3, end: Vec3, first: Double, last: Double): List<Double> {
        val linear = 2.0 * (start dot tangent)
        val square = (tangent dot tangent) + 2.0 * ((start dot end) - first * last)
        val cubic = 2.0 * (tangent dot end)
        val fourth = (end dot end) - last * last
        val bends = quadraticRoots(6.0 * fourth, 3.0 * cubic, square)
        val turns = splitAt(bends, OfNumber { t -> ((4.0 * fourth * t + 3.0 * cubic) * t + 2.0 * square) * t + linear })
        val gap = OfNumber { t ->
            val radial = start + (tangent + end * t) * t
            val radius = first + last * t * t
            (radial dot radial) - radius * radius
        }
        return splitAt(turns, gap)
    }

    // Keep the dividing points for multiple roots, then check every candidate against the unsquared contacts.
    private fun splitAt(extrema: List<Double>, value: OfNumber): List<Double> {
        val ends = (listOf(-1.0, 1.0) + extrema.filter { it > -1.0 && it < 1.0 }).sorted()
        return ends + ends.zipWithNext().mapNotNull { (lo, hi) ->
            val left = value(lo)
            val right = value(hi)
            if (left * right < 0.0) monotoneRoot(value, lo, hi, left, right) else null
        }
    }
}
