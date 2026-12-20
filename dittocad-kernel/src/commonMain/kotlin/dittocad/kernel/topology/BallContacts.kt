package dittocad.kernel.topology

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import kotlin.math.PI

internal fun rollingContact(a: Face, b: Face): SurfaceIntersection.Curves? = a.ballContact(b) ?: b.ballContact(a)

private fun Face.ballContact(other: Face): SurfaceIntersection.Curves? {
    val pipe = surface as? Pipe ?: return null
    val support = other.surface
    if (pipe.varies || edges.size != SECTION_EDGES || !pipe.rollsOn(support)) return null
    val contact = edges.firstNotNullOfOrNull { edge ->
        (edge.curve as? ContactCurve)?.takeIf { it.spine === pipe.spine && it.surface == support }
    } ?: return null
    return SurfaceIntersection.Curves(listOf(contact), touching = listOf(contact))
}

private fun Pipe.rollsOn(support: Surface): Boolean {
    val path = spine as? IntersectionCurve ?: return false
    val offsets = listOf(path.first, path.second)
    return when (support) {
        is Cylinder -> support.offset(radius) in offsets || (support.radius > radius && support.offset(-radius) in offsets)
        is Cone, is Plane -> support.offset(radius) in offsets || support.offset(-radius) in offsets
        is Sphere -> support.offset(radius) in offsets || (support.radius > radius && support.offset(-radius) in offsets)
        is Torus -> support.offset(radius) in offsets || (support.minor > radius && support.offset(-radius) in offsets)
        is BSplineSurface -> OffsetSurface(support, radius) in offsets || OffsetSurface(support, -radius) in offsets
        is OffsetSurface -> OffsetSurface(support.base, support.distance + radius) in offsets ||
            OffsetSurface(support.base, support.distance - radius) in offsets
        else -> false
    }
}

internal fun Face.inBallSection(p: Vec3, parameter: Double, pipe: Pipe): Boolean? {
    if (pipe.varies || loops.size != 1 || edges.size != SECTION_EDGES) return null
    val contacts = edges.filter { (it.curve as? ContactCurve)?.spine === pipe.spine }
    if (contacts.size != 2 || !betweenRings(contacts.first(), contacts.last(), pipe)) return null
    val first = contacts.first()
    val last = contacts.last()
    val u = pipe.spine.period?.let { wrapped(parameter, first.start, it) } ?: parameter
    if (u !in first.start..first.end) return false
    val centre = pipe.spine.point(u)
    val a = first.curve.point(u) - centre
    val b = last.curve.point(u) - centre
    val ray = p - centre
    val axis = a cross b
    return if (axis.length == 0.0) null else ((a cross ray) dot axis) >= 0.0 && ((ray cross b) dot axis) >= 0.0
}

private const val SECTION_EDGES = 2 + 2 // Two contact curves and two end arcs.

private fun Face.betweenRings(first: Edge, last: Edge, pipe: Pipe): Boolean {
    if (first.start != last.start || first.end != last.end) return false
    val ends = edges.filter { it.curve is Circle && it.end - it.start < PI }
    return ends.size == 2 && listOf(first.start, first.end).all { t ->
        val centre = pipe.spine.point(t)
        ends.any { edge -> (edge.curve as Circle).frame.origin == centre }
    }
}
