package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

internal class OutwardBevels(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    private class End(val face: Face, val rim: Circle)

    fun tool(face: Face, thickness: Double, flush: (Face) -> Boolean): Body? {
        val cone = face.surface as? Cone ?: return null
        if (face.edges.size != 2 || face.name in open || abs(cone.slope) <= fit.angular) return null
        return joinedTool(face, thickness, flush)
    }

    private fun joinedTool(face: Face, thickness: Double, flush: (Face) -> Boolean): Body? {
        val cone = face.surface as Cone
        val ends = face.edges.mapNotNull { end(face, cone, it) }
        val tube = ends.singleOrNull { it.face.surface is Cylinder } ?: return null
        val top = ends.singleOrNull { it.face.surface is Plane } ?: return null
        val held = top.face.name in open
        return if (aligned(face, tube) && (!held || flush(top.face))) {
            val endsAt = if (held) 0.0 else thickness
            val rim = Rim(tube.rim, top.rim, top.face.normalAt(top.rim.frame.origin))
            rim.revolve(face, thickness, endsAt, fit)
        } else {
            null
        }
    }

    private class Rim(val neck: Circle, val lip: Circle, val z: Vec3) {
        fun revolve(face: Face, thickness: Double, end: Double, fit: Tolerance): Body? {
            val cone = face.surface as Cone
            val height = (lip.frame.origin - neck.frame.origin) dot z
            val sign = if (face.forward) 1.0 else -1.0
            val slope = abs(cone.slope)
            val span = (neck.radius - lip.radius) * sign
            val axial = (z cross cone.frame.z).length <= fit.angular
            if (!axial || height <= fit.linear || abs(span - slope * height) > fit.linear) return null
            val section = Section(neck.radius, lip.radius, height, slope, sign)
            val profile = section.profile(thickness, end, fit) ?: return null
            val frame = Frame(lip.frame.origin, lip.frame.x, z)
            val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
            return Solids.revolve(profile, frame, axis, TWO_PI, "bevel.${face.name.value}", fit).orNull()
        }
    }

    private fun end(face: Face, cone: Cone, edge: Edge): End? {
        val circle = edge.curve as? Circle ?: return null
        if (!edge.isClosed || abs(edge.end - edge.start - TWO_PI) > fit.angular) return null
        val offset = circle.frame.origin - cone.frame.origin
        val radius = cone.radius + cone.slope * (offset dot cone.frame.z)
        val axial = (circle.frame.z cross cone.frame.z).length <= fit.angular && (offset cross cone.frame.z).length <= fit.linear
        return if (axial && abs(circle.radius - radius) <= fit.linear) {
            incident(edge).singleOrNull { it !== face }?.let { End(it, circle) }
        } else {
            null
        }
    }

    private fun aligned(face: Face, end: End): Boolean {
        val tube = end.face.surface as Cylinder
        val offset = tube.frame.origin - end.rim.frame.origin
        return end.face.forward == face.forward && end.face.name !in open && abs(tube.radius - end.rim.radius) <= fit.linear &&
            (tube.frame.z cross end.rim.frame.z).length <= fit.angular && (offset cross tube.frame.z).length <= fit.linear
    }

    private class Section(val neck: Double, val lip: Double, val height: Double, val slope: Double, val sign: Double) {
        fun profile(t: Double, end: Double, fit: Tolerance): Profile? {
            // The offset cone meets the cylinder at this height. A held end can clip the entire cone away.
            val join = -height + t * slope / (hypot(1.0, slope) + 1.0)
            val radius = neck + sign * t
            val mouth = radius - sign * slope * max(0.0, end - join)
            if (radius <= fit.linear || mouth <= fit.linear || sign * (mouth - lip) <= fit.linear) return null
            val outline = buildList {
                add(Vec2(neck, -height))
                add(Vec2(lip, 0.0))
                if (end > 0.0) add(Vec2(lip, end))
                add(Vec2(mouth, end))
                if (join < end) add(Vec2(radius, join))
                add(Vec2(radius, -height))
            }
            return Profile.polygon(if (sign > 0.0) outline.asReversed() else outline)
        }
    }
}
