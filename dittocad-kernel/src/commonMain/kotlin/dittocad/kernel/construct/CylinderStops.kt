package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal class CylinderStops(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun on(face: Face, thickness: Double, back: Double): Stop? {
        val roll = face.surface as? Cylinder ?: return null
        if (!face.forward || face.name in open || face.loops.size != 1) return null
        if (roll.radius <= thickness) return null
        val (rails, ends) = face.edges.partition { it.curve is Line }
        if (rails.size != 2) return null
        if (rails.any { ((it.curve as Line).direction cross roll.frame.z).length > fit.angular }) return null
        return end(roll, ends, thickness, back)
    }

    fun shoulder(face: Face, thickness: Double): Face? {
        val roll = face.surface as? Cylinder ?: return null
        if (!face.forward || roll.radius <= thickness + fit.linear) return null
        val loop = face.loops.singleOrNull() ?: return null
        val feet = loop.coedges.mapNotNull { foot(face, it) }
        return if (feet.size == 2 && opposed(roll, feet.first(), feet.last())) {
            feet.first().flat.takeIf { above(face, roll, feet.first(), thickness) }
        } else {
            null
        }
    }

    private class Foot(val flat: Face, val point: Vec3, val out: Vec3)

    private fun foot(face: Face, use: Coedge): Foot? {
        val edge = use.edge
        if (edge.curve !is Ellipse) return null
        val flat = incident(edge).singleOrNull { it !== face && it.surface is Plane && it.name !in open } ?: return null
        val p = edge.midpoint
        val out = flat.normalAt(p)
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
        val inward = face.normalAt(p) cross (if (use.forward) tangent else -tangent)
        return Foot(flat, p, out).takeIf { (out dot inward) > fit.angular * inward.length }
    }

    private fun opposed(roll: Cylinder, first: Foot, last: Foot): Boolean {
        val out = first.out
        val across = roll.frame.z cross out
        val side = (first.point - roll.frame.origin) dot across
        val other = (last.point - roll.frame.origin) dot across
        val apart = min(side, other) < -fit.linear && max(side, other) > fit.linear
        return apart && (last.out - out).length <= fit.angular && abs((last.point - first.point) dot out) <= fit.linear
    }

    private fun above(face: Face, roll: Cylinder, foot: Foot, thickness: Double): Boolean {
        val frame = roll.frame
        val out = foot.out
        val share = thickness / roll.radius
        // The cylinder offset scales radial coordinates only. Project the trim along the resulting direction.
        val direction = out * (1.0 - share) + frame.z * (share * (frame.z dot out))
        val floor = ((foot.point - frame.origin) dot out) - thickness
        fun aboveFloor(d: Vec3): Boolean {
            val low = face.spanAlong(d.normalized())?.start ?: return false
            return low * d.length - (frame.origin dot d) > floor + fit.linear
        }
        return aboveFloor(out) && aboveFloor(direction)
    }

    private fun end(roll: Cylinder, ends: List<Edge>, thickness: Double, back: Double): Stop? {
        val rim = ends.singleOrNull { it.curve is Circle }?.curve as? Circle ?: return null
        val square = (rim.frame.z cross roll.frame.z).length <= fit.angular
        if (!square || roll.frame.offAxis(rim.frame.origin) > fit.linear) return null
        val edges = ends.filterNot { it.curve === rim }
        return when (edges.size) {
            1 -> edges.single().takeIf { it.curve is BSplineCurve || it.curve is IntersectionCurve }
                ?.let { junction(roll, rim, it, thickness, back) }
            2 -> clipped(roll, rim, edges, thickness, back)
            else -> null
        }
    }

    private fun clipped(roll: Cylinder, rim: Circle, edges: List<Edge>, thickness: Double, back: Double): Stop? {
        val pair = edges.mapNotNull { edge -> across(roll, edge)?.let { edge to it } }
        val floor = pair.singleOrNull { it.second.surface is Plane } ?: return null
        val joint = pair.singleOrNull { it.second.surface is Cylinder }?.first ?: return null
        val normal = floor.second.normalAtMiddleOf(floor.first)
        return tangentTip(roll, joint, floor.first)?.let { tip ->
            junction(roll, rim, joint, thickness, back)?.extended(roll, tip, normal, thickness, back)
        }
    }

    private fun across(roll: Cylinder, edge: Edge): Face? {
        if (edge.curve !is Ellipse && edge.curve !is BSplineCurve && edge.curve !is IntersectionCurve) return null
        return incident(edge).singleOrNull { it.surface !== roll && it.name !in open }
    }

    private fun tangentTip(roll: Cylinder, joint: Edge, floor: Edge): Vec3? {
        val tip = listOf(joint.startVertex, joint.endVertex).singleOrNull { it !== floor.startVertex && it !== floor.endVertex }
            ?: return null
        val rail = incident(joint).singleOrNull { it.surface === roll }?.edges?.singleOrNull {
            it.curve is Line && (it.startVertex === tip || it.endVertex === tip)
        } ?: return null
        val flat = incident(rail).singleOrNull { it.surface is Plane && it.name !in open } ?: return null
        val radial = roll.normal(roll.parameters(tip.position))
        return tip.position.takeIf { (radial - flat.normalAt(it)).length <= fit.angular }
    }

    private fun junction(roll: Cylinder, rim: Circle, joint: Edge, thickness: Double, back: Double): Stop? {
        val support = incident(joint).singleOrNull { it.surface !== roll && it.forward && it.name !in open } ?: return null
        val tube = support.surface as? Cylinder ?: return null
        val axis = roll.frame.z
        val towards = (joint.midpoint - rim.frame.origin) dot axis
        val direction = if (towards < 0.0) -axis else axis
        val inside = listOf(joint.startVertex.position, joint.midpoint, joint.endVertex.position).all {
            (support.normalAt(it) dot direction) < -fit.angular
        }
        val radius = tube.radius - thickness
        val outer = roll.radius + back
        if (!inside || tube.frame.offAxis(rim.frame.origin) <= radius + outer) return null
        val height = (rim.frame.origin - roll.frame.origin) dot axis
        return solve(tube, radius, radius - outer, roll, height)
    }

    // Stop once the entire end disk lies inside the offset support, then trim it to the actual intersection.
    private fun solve(tube: Cylinder, radius: Double, buried: Double, roll: Cylinder, height: Double): Stop? {
        val origin = roll.frame.origin
        val axis = roll.frame.z
        val normal = tube.frame.z
        val delta = origin - tube.frame.origin
        val cross = axis - normal * (axis dot normal)
        val speed = cross.length
        if (speed <= fit.angular) return null
        val toAxis = -((delta dot cross) / (speed * speed))
        val distance = tube.frame.offAxis(origin + axis * toAxis)
        if (distance + fit.linear >= buried) return null
        val span = sqrt((buried - distance) * (buried + distance)) / speed
        val end = if (height < toAxis) toAxis - span else toAxis + span
        return Stop(tube, radius, height, end)
    }

    inner class Stop(
        private val tube: Cylinder,
        private val radius: Double,
        private val from: Double,
        private val to: Double,
        private val extension: Body? = null,
    ) {
        // The tangent plane continues between the tilted rail and the end of the support's straight side.
        fun extended(roll: Cylinder, tip: Vec3, floor: Vec3, thickness: Double, back: Double): Stop? {
            val normal = roll.normal(roll.parameters(tip))
            val axis = roll.frame.z
            val h = (tip - roll.frame.origin) dot axis
            val direction = if (to > h) axis else -axis
            if ((floor cross tube.frame.z).length > fit.angular || (direction dot floor) <= fit.angular) return null
            val tangent = (normal cross direction).normalized()
            if (abs(tangent dot floor) <= fit.angular || abs(normal dot floor) > fit.angular) return null
            val reach = abs(to - h)
            val width = -reach * (direction dot floor) / (tangent dot floor)
            val triangle = listOf(Vec2(0.0, 0.0), Vec2(reach, 0.0), Vec2(reach, width))
            val path = Profile.polygon(if (width > 0) triangle else triangle.reversed())
            val base = Frame(tip - normal * thickness, direction, tangent)
            val leg = Solids.extrude(path, base, thickness + back, "shell.foot", fit).orNull()
            return leg?.let { Stop(tube, radius, from, to, it) }
        }

        fun wall(sector: (Double, Double) -> Body?): Body? {
            val raw = sector(min(from, to), max(from, to)) ?: return null
            val slab = if (extension == null) raw else Booleans.union(raw, extension, fit).orNull() ?: return null
            val frame = tube.frame
            val high = slab.bounds.reachAlong(frame.origin, frame.z) + radius
            val low = -slab.bounds.reachAlong(frame.origin, -frame.z) - radius
            val start = frame.copy(origin = frame.origin + frame.z * low)
            val limit = Solids.cylinder(radius, high - low, "shell.stop", start, fit).orNull() ?: return null
            return Booleans.subtract(slab, limit, fit).orNull()
        }
    }
}
