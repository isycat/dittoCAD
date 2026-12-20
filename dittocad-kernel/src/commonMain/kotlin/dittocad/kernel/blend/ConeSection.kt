package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cosh
import kotlin.math.hypot

// An axial plane off the cone's axis cuts one sheet in a hyperbola.
internal class ConeSection(private val cone: Cone, private val plane: Plane, private val tolerance: Tolerance) {
    private val axis = cone.frame.z
    private val normal = plane.frame.z
    private val tilt = axis dot normal

    fun edge(from: Vertex, to: Vertex): Edge? {
        if (abs(tilt) > tolerance.angular || cone.slope == 0.0) return null
        val across = normal - axis * tilt
        val offset = ((plane.frame.origin - cone.frame.origin) dot normal) / across.length
        if (abs(offset) <= tolerance.linear) return null
        val apex = cone.frame.origin - axis * (cone.radius / cone.slope)
        val base = apex + across.normalized() * offset
        val line = (axis cross normal).normalized()
        return span(from, to, base, line, abs(offset))
    }

    private fun span(from: Vertex, to: Vertex, base: Vec3, line: Vec3, height: Double): Edge? {
        val a = coordinate(from, line, base, height) ?: return null
        val b = coordinate(to, line, base, height) ?: return null
        return arc(a, b, base)?.let { Edge(it, 0.0, 1.0, from, to) }
    }

    private fun arc(a: Station, b: Station, base: Vec3): BSplineCurve? {
        // At station t the radial and tangential coordinates are h cosh(t) and h sinh(t).
        val weight = cosh((a.t - b.t) / 2)
        val centre = base + ((a.point + b.point) / 2.0 - base) / (weight * weight)
        val poles = listOf(a.point, centre, b.point)
        if (poles.any { abs(plane.signedDistance(it)) > tolerance.linear }) return null
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        return BSplineCurve(2, knots, poles, listOf(1.0, weight, 1.0))
    }

    private class Station(val t: Double, val point: Vec3)

    private fun coordinate(vertex: Vertex, line: Vec3, base: Vec3, height: Double): Station? {
        val run = (vertex.position - base) dot line
        val point = base + line * run + axis * (hypot(height, run) / cone.slope)
        if (point.distanceTo(vertex.position) > tolerance.linear) return null
        return Station(asinh(run / height), point)
    }
}
