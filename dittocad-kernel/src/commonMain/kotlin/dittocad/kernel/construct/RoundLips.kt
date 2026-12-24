package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

internal class RoundLips(private val wall: Double, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun trim(slot: Face, core: Body): Body? {
        val tube = slot.surface as? Cylinder ?: return core
        if (slot.forward || tube.radius <= wall + fit.linear || slot.loops.size != 1) return core
        val ends = slot.edges.mapNotNull { edge -> end(slot, edge, tube) }
        return ends.fold(core) { cavity, end -> cutCavity(cavity, end, fit) ?: return null }
    }

    private fun end(slot: Face, edge: Edge, tube: Cylinder): Body? {
        val arc = edge.curve as? Circle ?: return null
        val roll = incident(edge).singleOrNull { it !== slot && it.forward } ?: return null
        val torus = roll.surface as? Torus ?: return null
        val parallel = (arc.frame.z cross tube.frame.z).length <= fit.angular && (arc.frame.z cross torus.frame.z).length <= fit.angular
        if (!parallel || torus.minor >= wall || abs(arc.radius - tube.radius) > fit.linear) return null
        return shoulder(roll, edge, torus)?.let { step ->
            val mate = incident(step).singleOrNull { it !== roll && it.surface is Plane }
            mate?.let { stop(edge, arc, it.normalAtMiddleOf(step), step, torus) }
        }
    }

    private fun shoulder(roll: Face, edge: Edge, torus: Torus): Edge? {
        val at = edge.midpoint
        val axis = torus.frame.z
        val offset = at - torus.frame.origin
        if (abs(offset dot axis) > fit.linear || abs(offset.length - torus.major + torus.minor) > fit.linear) return null
        return roll.edges.singleOrNull { rim ->
            val circle = rim.curve as? Circle
            circle != null && abs(circle.radius - torus.major) <= fit.linear && (circle.frame.z cross axis).length <= fit.angular
        }
    }

    private fun stop(edge: Edge, arc: Circle, normal: Vec3, step: Edge, torus: Torus): Body? {
        val centre = arc.frame.origin
        val height = (step.midpoint - centre) dot normal
        if (abs(height - torus.minor) > fit.linear || (normal cross arc.frame.z).length > fit.angular) return null
        val sweep = edge.end - edge.start
        if (centre.distanceTo(torus.frame.origin) > fit.linear || abs(sweep - (step.end - step.start)) > fit.angular) return null
        val first = if ((arc.frame.z dot normal) > 0.0) edge.startVertex else edge.endVertex
        val radial = (first.position - centre).normalized()
        val frame = Frame(centre, radial, normal)
        val a = arc.radius - wall
        val b = arc.radius + wall
        val low = height - wall
        val high = height + wall
        val path = Profile.polygon(listOf(Vec2(a, low), Vec2(b, low), Vec2(b, high), Vec2(a, high)))
        return Solids.revolve(path, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), sweep, "shell.lip", fit).orNull()
    }
}
