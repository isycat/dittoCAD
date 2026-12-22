package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.edgesMeeting
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

internal class BoredOpening(
    private val body: Body,
    private val core: Body,
    private val slot: Face,
    private val wall: Double,
    private val fit: Tolerance,
) {
    private val normal = slot.normalAt(slot.edges.first().midpoint)

    fun tool(floor: Face, name: String): Body? {
        val bores = slot.loops.mapNotNull { it.coedges.singleOrNull()?.edge }
        if (bores.size != slot.loops.size - 1 || floor.loops.size != slot.loops.size) return null
        val outline = slot.edges - bores.toSet()
        if (!outline.all(::straight)) return null
        val start = Prisms.of(floor, wall, "$name.exit", fit).orNull()
        return bores.foldIndexed(start) { index, tool, edge ->
            tool?.let { trimmed(it, floor, edge, "$name.bore$index") }
        }
    }

    private fun straight(edge: Edge): Boolean {
        val side = body.facesOn(edge).singleOrNull { it !== slot } ?: return false
        val alignment = side.normalAt(edge.midpoint) dot normal
        val upright = edge.curve is Line && side.surface is Plane && abs(alignment) <= fit.angular
        return upright || wall * (1.0 - alignment) <= fit.linear
    }

    private fun trimmed(tool: Body, floor: Face, edge: Edge, name: String): Body? {
        val arc = edge.curve as? Circle ?: return null
        val sleeve = sleeve(floor, edge, arc) ?: return null
        val surface = body.facesOn(edge).singleOrNull { it !== slot && !it.forward }?.surface
        return when (surface) {
            is Cylinder -> tool.takeIf {
                (surface.frame.z cross normal).length <= fit.angular && abs(sleeve.radius - arc.radius - wall) <= fit.linear
            }
            is Cone -> plug(arc, sleeve, surface, name)?.let { Booleans.subtract(tool, it, fit).orNull() }
            else -> null
        }
    }

    private fun sleeve(floor: Face, edge: Edge, arc: Circle): Circle? {
        if (!edge.isClosed || (arc.frame.z cross normal).length > fit.angular) return null
        val centre = arc.frame.origin - normal * wall
        return core.edgesMeeting(edge.bounds, wall + fit.linear).singleOrNull { candidate ->
            val circle = candidate.curve as? Circle
            val aligned = circle != null && circle.frame.origin.distanceTo(centre) <= fit.linear
            candidate.isClosed && aligned && floor in core.facesOn(candidate)
        }?.curve as? Circle
    }

    private fun plug(arc: Circle, sleeve: Circle, cone: Cone, name: String): Body? {
        if ((cone.frame.z cross normal).length > fit.angular) return null
        val taper = cone.slope * (cone.frame.z dot normal)
        val high = arc.radius + wall * hypot(1.0, taper)
        val low = high - wall * taper
        if (taper < 0.0 || low > sleeve.radius + fit.linear) return null
        val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(low, 0.0), Vec2(high, wall), Vec2(0.0, wall)))
        val frame = Frame(arc.frame.origin - normal * wall, arc.frame.x, normal)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(profile, frame, axis, 2 * PI, name, fit).orNull()
    }
}
