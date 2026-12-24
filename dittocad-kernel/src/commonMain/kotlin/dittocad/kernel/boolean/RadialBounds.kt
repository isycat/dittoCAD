package dittocad.kernel.boolean

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.hypot

internal fun supportsApart(first: Face, second: Face, reach: Double): Boolean {
    if (!first.surface.hasProjectionBound && !second.surface.hasProjectionBound) return false
    val shared = first.extent.intersection(second.extent).grown(reach)
    return first.surface.clearOf(shared, reach) || second.surface.clearOf(shared, reach)
}

internal fun supportsApart(edge: Edge, face: Face, reach: Double): Boolean {
    val curve = edge.curve
    if (curve is Line && !face.extent.meetsSegment(curve.point(edge.start), curve.direction, edge.end - edge.start, reach)) {
        return true
    }
    if (!face.surface.hasProjectionBound && curve !is Circle) return false
    val shared = edge.bounds.intersection(face.extent).grown(reach)
    return face.surface.clearOf(shared, reach) ||
        (curve is Circle && (shared.offPlane(curve.frame, reach) || RadialBounds(shared, curve.frame).misses(curve.radius, reach)))
}

private fun Aabb.offPlane(frame: Frame, reach: Double): Boolean {
    val n = frame.z
    val extent = size
    val half = (abs(n.x) * extent.x + abs(n.y) * extent.y + abs(n.z) * extent.z) * 0.5
    return abs((center - frame.origin) dot n) > half + reach
}

private val Surface.hasProjectionBound: Boolean get() = this is Plane || this is Cylinder || this is Cone || this is Torus

private fun Surface.clearOf(box: Aabb, reach: Double): Boolean = when (this) {
    is Plane -> box.offPlane(frame, reach)
    is Cylinder -> RadialBounds(box, frame).misses(radius, reach)
    is Cone -> RadialBounds(box, frame).misses(this, reach)
    is Torus -> major > minor && RadialBounds(box, frame).misses(this, reach)
    else -> false
}

// Projecting the box onto each local axis encloses its full range of heights and distances to the axis.
private class RadialBounds(box: Aabb, private val frame: Frame) {
    private val half = box.size * 0.5
    private val centre = frame.toLocal(box.center)
    private val dx = span(frame.x)
    private val dy = span(frame.y)
    private val least = hypot(maxOf(0.0, abs(centre.x) - dx), maxOf(0.0, abs(centre.y) - dy))
    private val most = hypot(abs(centre.x) + dx, abs(centre.y) + dy)

    private fun span(axis: Vec3): Double = half.x * abs(axis.x) + half.y * abs(axis.y) + half.z * abs(axis.z)

    fun misses(radius: Double, margin: Double): Boolean = most + margin < radius || least - margin > radius

    fun misses(cone: Cone, reach: Double): Boolean {
        val radius = abs(cone.radius + cone.slope * centre.z)
        val change = abs(cone.slope) * span(frame.z)
        return misses(radius, change + reach * hypot(cone.slope, 1.0))
    }

    fun misses(torus: Torus, reach: Double): Boolean {
        val dz = span(frame.z)
        val near = hypot(maxOf(0.0, torus.major - most, least - torus.major), maxOf(0.0, abs(centre.z) - dz))
        val far = hypot(maxOf(abs(torus.major - least), abs(torus.major - most)), abs(centre.z) + dz)
        return near > torus.minor + reach || far + reach < torus.minor
    }
}
