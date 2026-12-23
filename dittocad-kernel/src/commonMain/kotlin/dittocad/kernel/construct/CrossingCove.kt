package dittocad.kernel.construct

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal class CrossingCove(private val ridge: Cylinder, private val cove: Torus, private val size: Double) {
    private val plane = ridge.frame
    private val centre = cove.frame.origin - plane.z * cove.minor
    private val distance = (centre - plane.origin).length
    private val major = ridge.radius
    private val minimum = distance - major
    private val overlap = cove.major - minimum
    private val reach = size + cove.minor
    private val axis = atan2((centre - plane.origin) dot plane.y, (centre - plane.origin) dot plane.x)

    fun interval(oldMajor: Double, error: Double): ClosedFloatingPointRange<Double>? {
        if (distance - cove.major <= oldMajor + error || distance * distance <= major * major + cove.major * cove.major) return null
        if (overlap <= error || overlap >= reach - error || reach >= cove.major) return null
        val chord = sqrt(overlap * (cove.major + minimum) / (major * distance))
        val half = 2 * asin(chord / 2)
        return (axis - half..axis + half).takeIf { 2 * major * sin(half) > error && regular(half) }
    }

    // Centre speed is at least major. Bound the bend from the first two derivatives of separation.
    private fun regular(half: Double): Boolean {
        val depth = sqrt(reach * reach - overlap * overlap)
        val acceleration = major * distance / minimum
        // Separation is convex up to the tangent from the post, so speed peaks at contact and the two terms oppose.
        val speed = major * distance * sin(half) / cove.major
        val bend = maxOf(speed * speed * reach * reach / (depth * depth * depth), overlap * acceleration / depth)
        return size * sqrt(major * major + bend * bend) < major * major
    }

    // The projected radius grows up to contact, where twice the inward cosine times major exceeds the overlap.
    fun bounds(): Aabb {
        val depth = sqrt(reach * reach - overlap * overlap)
        val lift = cove.minor * overlap * overlap / (reach * (reach + depth))
        val floor = plane.origin - plane.z * size
        val top = plane.origin + plane.z * lift
        val x = plane.x
        val y = plane.y
        val span = Vec3(hypot(x.x, y.x), hypot(x.y, y.y), hypot(x.z, y.z)) * major
        return Aabb(floor - span, floor + span).union(Aabb(top - span, top + span))
    }

    fun path(span: ClosedFloatingPointRange<Double>): IntersectionCurve {
        val fence = cove.copy(minor = reach)
        val trace = Meeting(ridge, fence).trace(span, false) { u ->
            val at = plane.origin + (plane.x * cos(u) + plane.y * sin(u)) * major
            val excess = cove.major - at.distanceTo(centre)
            at + plane.z * (cove.minor - sqrt(reach * reach - excess * excess))
        }
        return IntersectionCurve(ridge, fence, trace)
    }
}
