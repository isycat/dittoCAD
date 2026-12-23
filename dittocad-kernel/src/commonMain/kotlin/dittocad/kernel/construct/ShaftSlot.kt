package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import kotlin.math.abs

internal class ShaftSlot(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = asked.over(body)

    fun moved(distance: Double): Body? {
        val cutter = tool(distance) ?: return null
        val made = Booleans.subtract(body, cutter, fit).orNull() ?: return null
        val floor = made.facesCalled(face.name).singleOrNull()?.surface as? Cylinder
        val target = (face.surface as Cylinder).radius + distance
        return made.takeIf { floor != null && abs(floor.radius - target) <= fit.linear && BodyCheck.soundSince(it, listOf(body), fit) }
    }

    fun tool(distance: Double): Body? {
        val surface = face.surface as? Cylinder ?: return null
        if (!face.forward || !distance.isFinite() || face.loops.size != 1) return null
        return if (distance < -fit.linear && surface.radius + distance > fit.linear) sector(surface, distance) else null
    }

    private fun sector(surface: Cylinder, distance: Double): Body? {
        val ends = face.edges.filter { it.curve is Circle }
        val sides = face.edges.filter { it.curve is Line }
        if (ends.size != 2 || sides.size != 2 || face.edges.size != ends.size + sides.size) return null
        return Slot(surface, surface.radius + distance).takeIf { slot -> sides.all { slot.smooth(it) } }?.tool(ends)
    }

    private fun across(owner: Face, edge: Edge) = neighbours(edge).singleOrNull { it !== owner }

    private inner class Slot(val source: Cylinder, val radius: Double) {
        val frame = source.frame
        val axis = frame.z

        fun smooth(edge: Edge): Boolean {
            val side = across(face, edge) ?: return false
            val groove = side.surface as? Cylinder ?: return false
            return !side.forward && (groove.frame.z cross axis).length <= fit.angular && smoothAlong(edge, face, side, fit)
        }

        private fun height(p: Vec3) = (p - frame.origin) dot axis

        private fun cap(edge: Edge): Double? {
            val plane = across(face, edge) ?: return null
            val normal = plane.normalAt(edge.midpoint)
            if (plane.surface !is Plane || (normal cross axis).length > fit.angular) return null
            return ringStop(plane, edge, normal)
        }

        private fun ringStop(plane: Face, edge: Edge, normal: Vec3): Double? {
            val ring = plane.loops.singleOrNull { loop -> loop.coedges.none { it.edge === edge } } ?: return null
            val stops = ring.coedges.map { stop(plane, it.edge, normal) ?: return null }
            return stops.firstOrNull()?.takeIf { at -> stops.all { abs(it - at) <= fit.linear } }
        }

        private fun stop(plane: Face, rim: Edge, normal: Vec3): Double? {
            val shaft = across(plane, rim) ?: return null
            val surface = shaft.surface as? Cylinder ?: return null
            val through = surface.radius > radius + fit.linear && surface.radius < source.radius - fit.linear
            val coaxial = frame.offAxis(surface.frame.origin) <= fit.linear && (surface.frame.z cross axis).length <= fit.angular
            if (!shaft.forward || !through || !coaxial) return null
            return beyond(shaft, rim, normal)
        }

        // The next shoulder limits the cut, even where another collar continues at a larger radius.
        private fun beyond(shaft: Face, rim: Edge, normal: Vec3): Double? {
            val end = shaft.edges.singleOrNull { it !== rim && it.curve is Circle } ?: return null
            val cap = across(shaft, end) ?: return null
            val ahead = ((end.midpoint - rim.midpoint) dot normal) > fit.linear
            val square = cap.surface is Plane && (cap.normalAt(end.midpoint) cross normal).length <= fit.angular
            return height(end.midpoint).takeIf { ahead && square }
        }

        fun tool(ends: List<Edge>): Body? {
            val limits = ends.map { cap(it) ?: return null }
            val arc = ends.first()
            val circle = arc.curve as Circle
            val start = if ((circle.frame.z dot axis) > 0) arc.startVertex else arc.endVertex
            val x = (start.position - circle.frame.origin).normalized()
            val low = limits.min()
            val high = limits.max()
            val outer = source.radius
            val polygon = listOf(Vec2(radius, low), Vec2(outer, low), Vec2(outer, high), Vec2(radius, high))
            val tool = Solids.revolve(
                Profile.polygon(polygon),
                Frame(frame.origin, x, axis),
                Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
                arc.end - arc.start,
                "${face.name.value}~slot",
                fit,
            ).orNull() ?: return null
            return Body(tool.faces.map(::named))
        }

        private fun named(side: Face): Face {
            val cylindrical = side.surface as? Cylinder ?: return side
            return if (abs(cylindrical.radius - radius) <= fit.linear) {
                Face(side.surface, side.forward, side.loops, face.name, face.origins)
            } else {
                side
            }
        }
    }
}
