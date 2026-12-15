package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

internal class ClosingRings(private val body: Body, asked: Tolerance, private val neighbours: (Edge) -> List<Face> = body::facesOn) {
    private val tolerance = asked.over(body)

    fun moved(name: FaceName, distance: Double): Body? {
        val face = body.faceCalled(name) ?: return null
        val cylinder = face.surface as? Cylinder ?: return null
        val whole = face.loops.size == 2 && face.loops.all { it.coedges.size == 1 }
        return if (whole) close(face, cylinder, if (face.forward) distance else -distance) else null
    }

    private fun close(face: Face, cylinder: Cylinder, change: Double): Body? {
        val ends = face.edges.map { edge ->
            val wall = neighbours(edge).singleOrNull { it !== face } ?: return null
            End(wall, edge)
        }
        val seam = meeting(ends.first(), ends.last(), cylinder) ?: return null
        return if (reached(cylinder, change, seam)) joined(face, ends, seam) else null
    }

    private fun meeting(one: End, other: End, cylinder: Cylinder): Circle? {
        val axis = cylinder.frame.z
        val a = one.wall.surface
        val b = other.wall.surface
        val cone = a as? Cone ?: b as? Cone ?: return null
        val second = if (a === cone) b else a
        val parallel = (axis cross cone.frame.z).length <= tolerance.angular
        return if (parallel && one.circular() && other.circular()) section(cone, second) else null
    }

    private fun section(cone: Cone, other: Surface): Circle? {
        val axis = cone.frame.z
        val height = when (other) {
            is Plane -> if ((other.frame.z cross axis).length <= tolerance.angular) {
                (other.frame.origin - cone.frame.origin) dot axis
            } else {
                null
            }
            is Cone -> height(cone, other)
            else -> null
        } ?: return null
        val radius = cone.radius + cone.slope * height
        val centre = cone.frame.origin + axis * height
        return if (radius > tolerance.linear) Circle(cone.frame.copy(origin = centre), radius) else null
    }

    private fun height(a: Cone, b: Cone): Double? {
        val axis = a.frame.z
        if ((axis cross b.frame.z).length > tolerance.angular || b.frame.offAxis(a.frame.origin) > tolerance.linear) return null
        val slope = b.slope * (b.frame.z dot axis)
        val radius = b.radius + slope * ((a.frame.origin - b.frame.origin) dot axis)
        return if (slope == a.slope) null else (radius - a.radius) / (a.slope - slope)
    }

    private fun reached(cylinder: Cylinder, change: Double, seam: Circle): Boolean {
        // The entire meeting circle must pass the old radius, even if the axes in a file differ.
        val offset = cylinder.frame.offAxis(seam.frame.origin)
        val delta = seam.radius - cylinder.radius
        val beyond = delta * change > 0.0 && abs(delta) > offset
        return beyond && seam.radius > offset && abs(delta) + offset <= abs(change)
    }

    private fun joined(face: Face, ends: List<End>, seam: Circle): Body? {
        val corner = Vertex(seam.point(0.0))
        val shared = Edge(seam, 0.0, 2 * PI, corner, corner)
        val changed = ends.associate { end -> end.wall to listOf(end.joined(shared, seam)) }
        val made = carriedBody(body, changed + (face to emptyList()), emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private class End(val wall: Face, private val edge: Edge) {
        fun circular(): Boolean = edge.isClosed && edge.curve is Circle

        fun joined(shared: Edge, seam: Circle): Face {
            val same = ((edge.curve as Circle).frame.z dot seam.frame.z) > 0.0
            return wall.withLoops(
                wall.loops.map { loop ->
                    Loop(loop.coedges.map { if (it.edge === edge) Coedge(shared, it.forward == same) else it })
                },
            )
        }
    }
}
