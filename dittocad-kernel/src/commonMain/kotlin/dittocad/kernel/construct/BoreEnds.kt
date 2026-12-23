package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal class BoreEnds(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun follows(loop: Loop, side: Face?, plane: Plane, radius: Double): Boolean {
        val shaft = side?.takeIf { it.forward }?.surface as? Cylinder ?: return false
        val edge = loop.coedges.singleOrNull()?.edge ?: return false
        val aligned = (shaft.frame.z cross plane.frame.z).length <= fit.angular
        return aligned && abs(shaft.radius - radius) <= fit.linear && circle(edge, shaft.frame) != null
    }

    private class End(val height: Double, val normal: Double)

    private fun circle(edge: Edge, frame: Frame): Circle? {
        val rim = edge.curve as? Circle ?: return null
        val aligned = (rim.frame.z cross frame.z).length <= fit.angular && frame.offAxis(rim.frame.origin) <= fit.linear
        return rim.takeIf { edge.isClosed && aligned && abs(edge.end - edge.start - rim.period) <= fit.angular }
    }

    private fun end(face: Face, shaft: Cylinder, edge: Edge): End? {
        val rim = circle(edge, shaft.frame)?.takeIf { abs(it.radius - shaft.radius) <= fit.linear } ?: return null
        val mate = incident(edge).singleOrNull { it !== face && it.name !in open } ?: return null
        val axis = shaft.frame.z
        val normal = mate.normalAtMiddleOf(edge)
        val flat = mate.surface is Plane && (normal cross axis).length <= fit.angular
        return End((rim.frame.origin - shaft.frame.origin) dot axis, if (flat) normal dot axis else 0.0)
    }

    fun bottom(face: Face, shaft: Cylinder, wall: Double): Body? {
        if (face.forward || face.edges.size != 2 || face.name in open) return null
        val ends = face.edges.mapNotNull { end(face, shaft, it) }.sortedBy { it.height }
        if (ends.isEmpty()) return notch(face, shaft, wall)
        if (ends.size != 2 || ends.first().height + fit.linear >= ends.last().height) return null
        val (low, high) = ends
        val start = if (low.normal > 0.0) low.height - wall else low.height
        val stop = if (high.normal < 0.0) high.height + wall else high.height
        return if (start < low.height || stop > high.height) annulus(shaft, start, stop, wall) else null
    }

    private fun floorArc(edge: Edge, shaft: Cylinder): Circle? {
        val arc = edge.curve as? Circle ?: return null
        val coaxial = shaft.frame.offAxis(arc.frame.origin) <= fit.linear && (arc.frame.z cross shaft.frame.z).length <= fit.angular
        return arc.takeIf { !edge.isClosed && coaxial && abs(arc.radius - shaft.radius) <= fit.linear }
    }

    private fun notch(face: Face, shaft: Cylinder, wall: Double): Body? {
        val rim = face.edges.singleOrNull { it.curve is Circle } ?: return null
        val arc = floorArc(rim, shaft) ?: return null
        val top = face.edges.single { it !== rim }
        val floor = incident(rim).singleOrNull { it !== face && it.name !in open && it.surface is Plane } ?: return null
        val outer = incident(top).singleOrNull { it !== face && it.forward && it.name !in open }?.surface as? Cylinder ?: return null
        val up = floor.normalAtMiddleOf(rim)
        val rises = ((top.midpoint - arc.frame.origin) dot up) > fit.linear
        return heightAboveFloor(arc, up, outer, wall)?.takeIf { rises }?.let { sector(rim, arc, up, it, wall) }
    }

    // The point of the arc nearest the outer axis in plan has the greatest height above the floor.
    private fun heightAboveFloor(arc: Circle, up: Vec3, outer: Cylinder, wall: Double): Double? {
        val axis = outer.frame.z
        if ((up cross arc.frame.z).length > fit.angular || abs(up dot axis) > fit.angular) return null
        val delta = arc.frame.origin - outer.frame.origin
        val level = delta dot up
        val nearest = abs(delta dot (up cross axis)) - arc.radius
        if (level <= fit.linear || nearest <= wall || nearest >= outer.radius) return null
        val rise = sqrt((outer.radius - nearest) * (outer.radius + nearest)) - level
        return rise.takeIf { it > fit.linear }
    }

    private fun sector(rim: Edge, arc: Circle, up: Vec3, height: Double, wall: Double): Body? {
        val centre = arc.frame.origin
        val axis = arc.frame.z
        val frame = Frame(centre, (arc.point(rim.start) - centre).normalized(), axis)
        val (low, high) = if ((axis dot up) > 0.0) -wall to height else -height to wall
        val inner = arc.radius
        val outer = inner + wall
        val section = Profile.polygon(listOf(Vec2(inner, low), Vec2(outer, low), Vec2(outer, high), Vec2(inner, high)))
        val turn = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(section, frame, turn, rim.end - rim.start, "shell.notch", fit).orNull()
    }

    // Only the annulus continues past the old floor. Its centre may contain another opening.
    private fun annulus(shaft: Cylinder, start: Double, stop: Double, wall: Double): Body? {
        val centre = Vec2(0.0, 0.0)
        val bore = ProfileLoop.Round(centre, shaft.radius, false)
        val profile = Profile(ProfileLoop.Round(centre, shaft.radius + wall), listOf(bore))
        val frame = shaft.frame.copy(origin = shaft.frame.origin + shaft.frame.z * start)
        return Solids.extrude(profile, frame, stop - start, "shell.hole", fit).orNull()
    }

    private class Rim(val edge: Edge, val radius: Double, val height: Double)

    private fun rim(edge: Edge, cone: Cone): Rim? {
        val arc = circle(edge, cone.frame) ?: return null
        val height = (arc.frame.origin - cone.frame.origin) dot cone.frame.z
        return Rim(edge, arc.radius, height).takeIf { abs(arc.radius - cone.radius - cone.slope * height) <= fit.linear }
    }

    private fun follows(face: Face, cone: Cone, rim: Rim): Boolean {
        val mate = incident(rim.edge).singleOrNull { it !== face && !it.forward && it.name !in open } ?: return false
        val tube = mate.surface as? Cylinder ?: return false
        val aligned = (tube.frame.z cross cone.frame.z).length <= fit.angular && tube.frame.offAxis(cone.frame.origin) <= fit.linear
        val far = mate.edges.singleOrNull { it !== rim.edge }?.let { circle(it, cone.frame) }
        val beyond = far?.let { (it.frame.origin - cone.frame.origin) dot cone.frame.z }
        val rises = beyond != null && (beyond - rim.height) * cone.slope > fit.linear
        return aligned && rises && abs(tube.radius - rim.radius) <= fit.linear
    }

    fun taper(face: Face, cone: Cone, wall: Double, profile: List<Vec2>): List<Vec2>? {
        if (face.forward || face.name in open || face.edges.size != 2) return null
        val rims = face.edges.mapNotNull { rim(it, cone) }.sortedBy { it.radius }
        val ends = rims.size == 2 && profile.size == 2 * rims.size
        if (!ends || !follows(face, cone, rims.last())) return null
        val (small, large) = rims
        val join = large.height - wall * cone.slope / (hypot(1.0, cone.slope) + 1.0)
        val within = (join - small.height) * cone.slope > fit.linear
        return if (within) trim(profile, large.radius + wall, join, cone.slope) else null
    }

    fun shoulder(face: Face, cone: Cone, wall: Double, profile: List<Vec2>): List<Vec2>? {
        if (!face.forward || face.name in open || profile.any { it.x <= fit.linear }) return null
        val circle = face.loops.mapNotNull { it.coedges.singleOrNull()?.edge?.let { edge -> rim(edge, cone) } }.minByOrNull { it.radius }
        if (circle == null || !onShaft(face, circle, cone)) return null
        val radius = circle.radius - wall
        val join = circle.height + wall * cone.slope / (hypot(1.0, cone.slope) + 1.0)
        return beyond(circle, Vec2(radius, join), profile)
    }

    private fun onShaft(face: Face, rim: Rim, cone: Cone): Boolean {
        val mate = incident(rim.edge).singleOrNull { it !== face && it.forward && it.name !in open } ?: return false
        val tube = mate.surface as? Cylinder ?: return false
        val aligned = (tube.frame.z cross cone.frame.z).length <= fit.angular && tube.frame.offAxis(cone.frame.origin) <= fit.linear
        return aligned && abs(tube.radius - rim.radius) <= fit.linear
    }

    // The shaft continues under the flare to the new crossing. The cone alone would close the bore.
    private fun beyond(rim: Rim, join: Vec2, profile: List<Vec2>): List<Vec2>? {
        val (a, b, c, d) = profile
        if (join.x <= fit.linear || join.y <= a.y + fit.linear || join.y >= d.y - fit.linear) return null
        return when {
            abs(rim.height - a.y) <= fit.linear && join.y > rim.height -> listOf(Vec2(join.x, a.y), b, c, d, join)
            abs(rim.height - d.y) <= fit.linear && join.y < rim.height -> listOf(a, b, c, Vec2(join.x, d.y), join)
            else -> null
        }
    }

    private fun trim(profile: List<Vec2>, radius: Double, join: Double, slope: Double): List<Vec2>? {
        val (a, b, c, d) = profile
        val corner = Vec2(radius, join)
        if (join <= a.y + fit.linear || join >= d.y - fit.linear) return null
        return if (slope > 0.0) {
            if (radius > d.x + fit.linear) listOf(a, b, corner, Vec2(radius, c.y), d) else null
        } else {
            if (radius > a.x + fit.linear) listOf(a, Vec2(radius, b.y), corner, c, d) else null
        }
    }
}
