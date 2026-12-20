package dittocad.kernel.construct

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.abs

// Radii for which the fillet touches the wall beyond the next groove, measured at that wall's two straight edges.
class GrooveContact internal constructor(val next: FaceName, private val enter: Double, private val leave: Double) {
    fun reaches(radius: Double): Boolean = radius > enter && radius < leave
}

fun grooveContacts(body: Body, floor: Face, tolerance: Tolerance): Map<FaceName, GrooveContact> {
    val groove = floor.surface as? Cylinder ?: return emptyMap()
    val fit = tolerance.over(body)
    return body.facesBeside(floor).mapNotNull { wall ->
        val carrier = wall.surface as? Cylinder ?: return@mapNotNull null
        val path = RimPath(body, carrier, groove, fit)
        path.across(floor, wall)?.let { wall.name to it }
    }.toMap()
}

private class RimPath(
    private val body: Body,
    private val carrier: Cylinder,
    private val groove: Cylinder,
    private val tolerance: Tolerance,
) {
    private val axis = carrier.frame
    private val centre = radial(groove.frame.origin)

    private fun radial(p: Vec3): Vec3 {
        val v = p - axis.origin
        return v - axis.z * (v dot axis.z)
    }

    private fun parallel(v: Vec3): Boolean = (axis.z cross v).length <= tolerance.angular

    private fun other(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    private fun rail(face: Face, from: Face): Edge? {
        val lines = face.edges.filter { edge -> (edge.curve as? Line)?.let { parallel(it.direction) } == true }
        if (lines.size != 2 || lines.none { other(face, it) === from }) return null
        return lines.singleOrNull { other(face, it) !== from }
    }

    fun across(floor: Face, wall: Face): GrooveContact? {
        if (!notch(floor) || !wall.forward) return null
        val near = rail(wall, floor) ?: return null
        return other(wall, near)?.takeIf { notch(it) && sameEnds(floor, wall, it) }?.let { through(wall, near, it) }
    }

    private fun notch(face: Face): Boolean {
        val cut = face.surface as? Cylinder ?: return false
        return !face.forward && parallel(cut.frame.z) && abs(axis.offAxis(cut.frame.origin) - carrier.radius) <= tolerance.linear
    }

    private fun sameEnds(first: Face, wall: Face, second: Face): Boolean {
        val ends = body.facesBeside(wall) - first - second
        return ends.size == 2 && ends.all { cap ->
            val across = when (val surface = cap.surface) {
                is Plane -> parallel(surface.frame.z)
                is Cone -> parallel(surface.frame.z) && axis.offAxis(surface.frame.origin) <= tolerance.linear
                else -> false
            }
            across && cap in body.facesBeside(first) && cap in body.facesBeside(second)
        }
    }

    private fun sameWall(face: Face): Boolean {
        val support = face.surface as? Cylinder ?: return false
        return face.forward && abs(support.radius - carrier.radius) <= tolerance.linear &&
            axis.offAxis(support.frame.origin) <= tolerance.linear && parallel(support.frame.z)
    }

    private fun through(wall: Face, near: Edge, second: Face): GrooveContact? {
        val far = rail(second, wall) ?: return null
        val last = other(second, far)?.takeIf(::sameWall) ?: return null
        return rail(last, second)?.let { end -> span(second.name, listOf(near, far, end).map { radial(it.midpoint) }) }
    }

    private fun span(second: FaceName, points: List<Vec3>): GrooveContact? {
        val side = centre cross points.first()
        if (points.any { abs(it.length - carrier.radius) > tolerance.linear || ((centre cross it) dot side) <= 0.0 }) return null
        val radii = points.map(::touch)
        val increasing = radii.zipWithNext().all { (a, b) -> b > a + tolerance.linear }
        return if (increasing && radii.first() > 0.0 && radii.last() < carrier.radius) {
            GrooveContact(second, radii[1] + tolerance.linear, radii.last() - tolerance.linear)
        } else {
            null
        }
    }

    // At contact p the centre of a fillet of radius r is p - r p / R, at distance r + g from the groove axis.
    private fun touch(p: Vec3): Double {
        val delta = p - centre
        return ((delta dot delta) - groove.radius * groove.radius) / (2 * (groove.radius + (delta dot p) / carrier.radius))
    }
}
