package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesMeeting
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sqrt

internal class CoveredChamfer(private val wall: Double, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    private class Rim(val edge: Edge, val circle: Circle) {
        val center = circle.frame.origin
        val r = circle.radius
        val sweep = edge.end - edge.start

        fun start(z: Vec3): Vec3 {
            val use = Coedge(edge, (circle.frame.z dot z) > 0.0)
            return (use.startVertex.position - center).normalized()
        }
    }

    private class Section(val foot: Rim, val lip: Rim, val frame: Frame, val height: Double, val slope: Double)

    private fun isBand(face: Face) = face.loops.size == 1 && face.edges.all { it.curve is Circle || it.curve is Line }

    private fun section(face: Face): Section? {
        val cone = face.surface as? Cone
        if (cone == null || !isBand(face) || abs(cone.slope) <= fit.angular) return null
        val rims = face.edges.mapNotNull { edge -> (edge.curve as? Circle)?.let { Rim(edge, it) } }.sortedBy { it.r }
        val z = cone.frame.z * sign(cone.slope)
        val square = rims.size == 2 && rims.all { rim ->
            (rim.circle.frame.z cross z).length <= fit.angular && cone.frame.offAxis(rim.center) <= fit.linear
        }
        if (!square || face.edges.count { it.curve is Line } != 2) return null
        val (foot, lip) = rims
        val x = foot.start(z)
        val height = (lip.center - foot.center) dot z
        val aligned = abs(foot.sweep - lip.sweep) * lip.r <= fit.linear && x.distanceTo(lip.start(z)) * lip.r <= fit.linear
        return if (height > fit.linear && aligned && abs(lip.r - foot.r - height * abs(cone.slope)) <= fit.linear) {
            Section(foot, lip, Frame(foot.center, x, z cross x), height, abs(cone.slope))
        } else {
            null
        }
    }

    private fun mate(face: Face, edge: Edge) = incident(edge).singleOrNull { it !== face }

    private fun smooth(face: Face): Boolean = face.edges.filter { it.curve is Line }.all { edge ->
        val side = mate(face, edge)
        side != null && face.normalAtMiddleOf(edge).distanceTo(side.normalAtMiddleOf(edge)) * wall <= fit.linear
    }

    private fun aligned(frame: Frame, axis: Frame): Boolean =
        (frame.z cross axis.z).length <= fit.angular && frame.offAxis(axis.origin) <= fit.linear

    private sealed class Joint(val height: Double) {
        class Straight(height: Double, val rate: Double) : Joint(height)
        class Rounded(height: Double, val center: Vec2) : Joint(height)
    }

    private fun joint(slot: Face, rim: Section): Joint? {
        val tube = mate(slot, rim.foot.edge)
        val shaft = tube?.surface as? Cylinder
        val cap = mate(slot, rim.lip.edge)
        if (shaft == null || cap == null) return null
        val held = !tube.forward && !cap.forward && abs(shaft.radius - rim.foot.r) <= fit.linear
        if (!held || !aligned(shaft.frame, rim.frame) || !smooth(slot)) return null
        val radius = shaft.radius + wall
        val meet = when (val surface = cap.surface) {
            is Cone -> onCone(rim, radius, surface)
            is Torus -> onRound(rim, radius, surface)
            else -> null
        }
        // The sharp offset corner must lie strictly behind the picked surface.
        return meet?.takeIf {
            val gap = radius - rim.foot.r - it.height * rim.slope
            radius < rim.lip.r && it.height > 0.0 && gap > fit.linear * hypot(1.0, rim.slope)
        }
    }

    private fun onCone(rim: Section, radius: Double, cap: Cone): Joint? {
        val rate = cap.slope * sign(cap.frame.z dot rim.frame.z)
        if (!aligned(cap.frame, rim.frame) || rate <= rim.slope) return null
        val height = rim.height + (radius - rim.lip.r - wall * hypot(1.0, rate)) / rate
        return Joint.Straight(height, rate)
    }

    private fun onRound(rim: Section, radius: Double, cap: Torus): Joint? {
        val center = Vec2(cap.major, (cap.frame.origin - rim.foot.center) dot rim.frame.z)
        val x = radius - center.x
        val r = cap.minor + wall
        val onFlank = x > fit.linear && x < r
        if (!aligned(cap.frame, rim.frame) || !onFlank || center.y <= rim.height) return null
        return Joint.Rounded(center.y - sqrt((r - x) * (r + x)), center)
    }

    fun cut(slot: Face, name: String, closed: () -> Body?): Body? {
        val rim = slot.takeUnless { it.forward }?.let(::section) ?: return null
        val joint = joint(slot, rim) ?: return null
        return outcomeOf {
            val solid = closed()
            solid?.let { cutInside(it, slot, rim, joint, name) }
        }.orNull()
    }

    private fun cutInside(solid: Body, slot: Face, rim: Section, joint: Joint, name: String): Body? {
        val inside = solid.facesMeeting(slot.bounds, wall + fit.linear).mapNotNull { face ->
            if (face.forward) section(face)?.takeIf { matches(rim, it) } else null
        }.singleOrNull() ?: return null
        val profile = profile(rim, inside, joint) ?: return null
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val plane = Frame(inside.frame.origin, inside.frame.x, inside.frame.z)
        val tool = Solids.revolve(profile, plane, axis, inside.foot.sweep, name, fit).orNull()
        val made = tool?.let { Booleans.subtract(solid, it, fit).orNull() }
        return made?.takeIf {
            it.faceCalled(slot.name) === slot && BodyCheck.soundSince(it, listOf(solid), fit)
        }
    }

    private fun matches(rim: Section, inside: Section): Boolean {
        val radius = rim.foot.r + wall
        val frame = rim.frame
        val other = inside.frame
        val displacement = (other.origin - frame.origin) dot frame.z
        val offset = inside.foot.r - rim.foot.r - displacement * rim.slope
        return abs(inside.foot.r - radius) <= fit.linear && aligned(frame, other) && (frame.z dot other.z) > 0.0 &&
            frame.x.distanceTo(other.x) * radius <= fit.linear &&
            abs(inside.foot.sweep - rim.foot.sweep) * radius <= fit.linear &&
            abs(inside.slope - rim.slope) * inside.height <= fit.linear && abs(offset - wall * hypot(1.0, rim.slope)) <= fit.linear
    }

    private fun side(joint: Joint, shift: Double, tip: Vec2, end: Vec2): Segment? {
        if (joint is Joint.Straight) {
            val rate = joint.rate
            val error = abs(end.x - tip.x - rate * (end.y - tip.y))
            return Segment.LineTo(end).takeIf { error <= fit.linear * hypot(1.0, rate) }
        }
        val arc = (joint as Joint.Rounded).center
        val center = Vec2(arc.x, arc.y - shift)
        val sameRadius = abs((end - center).length - (tip - center).length) <= fit.linear
        return Segment.ArcTo(end, center, true).takeIf { sameRadius && end.y < center.y }
    }

    private fun profile(rim: Section, inside: Section, joint: Joint): Profile? {
        val shift = (inside.frame.origin - rim.frame.origin) dot rim.frame.z
        val start = Vec2(inside.foot.r, 0.0)
        val tip = Vec2(inside.foot.r, joint.height - shift)
        val end = Vec2(inside.lip.r, inside.height)
        if (tip.y <= fit.linear || end.y <= tip.y + fit.linear) return null
        val side = side(joint, shift, tip, end) ?: return null
        return Profile(ProfileLoop.Path(start, listOf(Segment.LineTo(tip), side, Segment.LineTo(start))))
    }
}
