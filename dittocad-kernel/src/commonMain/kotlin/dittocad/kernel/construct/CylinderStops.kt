package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal class CylinderStops(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun on(face: Face, thickness: Double, back: Double): Stop? {
        val roll = face.surface as? Cylinder ?: return null
        if (!face.forward || face.name in open || face.loops.size != 1) return null
        if (roll.radius <= thickness) return null
        val (rails, ends) = face.edges.partition { it.curve is Line }
        if (rails.size != 2 || ends.size != 2) return null
        if (rails.any { ((it.curve as Line).direction cross roll.frame.z).length > fit.angular }) return null
        return end(roll, ends, thickness, back)
    }

    private fun end(roll: Cylinder, ends: List<Edge>, thickness: Double, back: Double): Stop? {
        val rim = ends.singleOrNull { it.curve is Circle }?.curve as? Circle ?: return null
        val joint = ends.singleOrNull { it.curve is BSplineCurve || it.curve is IntersectionCurve } ?: return null
        val square = (rim.frame.z cross roll.frame.z).length <= fit.angular
        if (!square || roll.frame.offAxis(rim.frame.origin) > fit.linear) return null
        return junction(roll, rim, joint, thickness, back)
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

    inner class Stop(private val tube: Cylinder, private val radius: Double, private val from: Double, private val to: Double) {
        fun wall(sector: (Double, Double) -> Body?): Body? {
            val slab = sector(min(from, to), max(from, to)) ?: return null
            val frame = tube.frame
            val high = slab.bounds.reachAlong(frame.origin, frame.z) + radius
            val low = -slab.bounds.reachAlong(frame.origin, -frame.z) - radius
            val start = frame.copy(origin = frame.origin + frame.z * low)
            val limit = Solids.cylinder(radius, high - low, "shell.stop", start, fit).orNull() ?: return null
            return Booleans.subtract(slab, limit, fit).orNull()
        }
    }
}
