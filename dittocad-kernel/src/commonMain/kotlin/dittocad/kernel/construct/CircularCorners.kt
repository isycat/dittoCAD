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
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

internal class CircularCorners(private val thickness: Double, private val fit: Tolerance, private val body: Body) {
    private class Rim(val edge: Edge, val circle: Circle, val floor: Face, val side: Face)

    fun joins(local: List<Face>, open: Set<FaceName>, nearby: (Edge) -> List<Edge>): List<Body>? {
        val floors = local.asSequence().filter { it.surface is Plane && it.name !in open }
        val rims = floors.flatMap { floor ->
            floor.loops.asSequence().flatMap { it.coedges }.mapNotNull { rim(it, floor, open) }
        }
        return rims.filter { it.reachedBy(nearby(it.edge)) }.toList().map {
            turn(it.edge, it.circle, it.floor, it.side) ?: return null
        }
    }

    private fun rim(use: Coedge, floor: Face, open: Set<FaceName>): Rim? {
        val circle = use.edge.curve as? Circle ?: return null
        val side = body.facesOn(use.edge).singleOrNull { it !== floor && it.name !in open } ?: return null
        return Rim(use.edge, circle, floor, side).takeIf { inside(use, circle, floor, side) }
    }

    private fun inside(use: Coedge, circle: Circle, floor: Face, side: Face): Boolean {
        val axis = when (val surface = side.surface) {
            is Cylinder -> surface.frame
            is Cone -> surface.frame
            else -> return false
        }
        val z = circle.frame.z
        val edge = use.edge
        val n = floor.normalAt(edge.midpoint)
        val aligned = (z cross axis.z).length <= fit.angular && (n cross z).length <= fit.angular
        if (!aligned || ((circle.frame.origin - axis.origin) cross z).length > fit.linear) return false
        val along = circle.derivative((edge.start + edge.end) / 2)
        val inward = if (use.forward) -along else along
        return (n dot (side.normalAt(edge.midpoint) cross inward)) > fit.angular * along.length
    }

    private fun Rim.reachedBy(edges: List<Edge>): Boolean {
        val inward = -floor.normalAt(edge.midpoint)
        return edges.any { rim ->
            val arc = rim.curve as? Circle ?: return@any false
            val offset = arc.frame.origin - circle.frame.origin
            val depth = offset dot inward
            val clipped = side.surface is Cylinder && depth > 0.0 && depth < thickness - fit.linear
            val shift = if (clipped) inward * depth else Vec3.ZERO
            (offset - shift).length <= fit.linear && abs(arc.radius - circle.radius) <= fit.linear &&
                (arc.frame.z cross circle.frame.z).length <= fit.angular && edge.distanceTo(rim.midpoint - shift) <= fit.linear
        }
    }

    private fun turn(edge: Edge, circle: Circle, floor: Face, side: Face): Body? {
        val axis = circle.frame.z
        val radial = (circle.point(edge.start) - circle.frame.origin).normalized()
        val frame = Frame(circle.frame.origin, radial, axis)
        val normal = side.normalAt(circle.point(edge.start))
        val rise = -thickness * (floor.normalAt(edge.midpoint) dot axis)

        // The shifted generator satisfies n · (dr, dz) = -thickness at both floor heights.
        fun radius(z: Double) = circle.radius - (thickness + z * (normal dot axis)) / (normal dot radial)

        val r = circle.radius
        val profile = listOf(Vec2(r, 0.0), Vec2(r, rise)) + inset(rise, radius(rise), radius(0.0))
        val line = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val name = "join.${floor.name}.${side.name}"
        return Solids.revolve(Profile.polygon(profile), frame, line, edge.end - edge.start, name, fit).orNull()
    }

    // Where the inner generator reaches the axis, the rest of the sector is solid.
    private fun inset(rise: Double, floor: Double, rim: Double): List<Vec2> {
        val from = Vec2(maxOf(0.0, floor), rise)
        val to = Vec2(maxOf(0.0, rim), 0.0)
        if (minOf(floor, rim) >= 0.0 || maxOf(floor, rim) <= 0.0) return listOf(from, to)
        val apex = Vec2(0.0, rise * (rim / (rim - floor)))
        return if (apex.distanceTo(from) <= fit.linear || apex.distanceTo(to) <= fit.linear) {
            listOf(from, to)
        } else {
            listOf(from, apex, to)
        }
    }
}
