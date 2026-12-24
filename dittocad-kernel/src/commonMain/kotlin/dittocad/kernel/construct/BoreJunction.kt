package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin

internal class BoreJunction(private val wall: Double, private val fit: Tolerance, private val open: Set<FaceName>) {
    fun trim(core: Body, tips: List<Face>, incident: (Edge) -> List<Face>, cut: (Body, Body) -> Body?): Body =
        tips.fold(core) { cavity, side ->
            tool(side, incident)?.let { cut(cavity, it) } ?: cavity
        }

    fun tool(side: Face, incident: (Edge) -> List<Face>): Body? {
        val bore = side.surface as? Cylinder ?: return null
        if (side.name in open || !isTip(side)) return null
        val edge = side.edges.singleOrNull { it.curve is Circle && !it.isClosed } ?: return null
        val face = incident(edge).singleOrNull { it !== side && it.forward && it.name !in open }
        val cone = face?.surface as? Cone ?: return null
        val arc = edge.curve as Circle
        return if (aligned(arc, bore, cone)) sector(side, edge, arc, cone) else null
    }

    private fun aligned(arc: Circle, bore: Cylinder, cone: Cone): Boolean {
        val slope = abs(cone.slope)
        val scale = hypot(1.0, slope)
        val radius = arc.radius
        val enough = slope > fit.angular && radius <= wall * scale && radius > wall / scale + fit.linear
        return enough && coaxial(arc, bore, cone) && abs(cone.signedDistance(arc.point(0.0))) <= fit.linear
    }

    private fun coaxial(arc: Circle, bore: Cylinder, cone: Cone): Boolean {
        val axis = arc.frame.z
        val centre = arc.frame.origin
        return (axis cross bore.frame.z).length <= fit.angular && (axis cross cone.frame.z).length <= fit.angular &&
            bore.frame.offAxis(centre) <= fit.linear && cone.frame.offAxis(centre) <= fit.linear &&
            abs(arc.radius - bore.radius) <= fit.linear
    }

    private fun sector(side: Face, edge: Edge, arc: Circle, cone: Cone): Body? {
        val axis = cone.frame.z * sign(cone.slope)
        val centre = arc.frame.origin
        val tip = side.loops.single().coedges.singleOrNull { it.startVertex !== edge.startVertex && it.startVertex !== edge.endVertex }
        val point = tip?.startVertex?.position ?: return null
        val depth = (centre - point) dot axis
        val sweep = edge.end - edge.start
        val along = (axis dot arc.frame.z) > 0.0
        val x = (arc.point(if (along) edge.start else edge.end) - centre).normalized()
        val frame = Frame(centre, x, axis)
        val slope = abs(cone.slope)
        val rise = wall * slope / hypot(1.0, slope)
        val reaches = depth > fit.linear && depth < rise
        if (sweep > PI || !reaches || !between(frame, point, sweep)) return null
        val profile = section(arc.radius, slope, depth)
        return Solids.revolve(profile, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), sweep, "shell.rim", fit).orNull()
    }

    private fun between(frame: Frame, point: Vec3, sweep: Double): Boolean {
        val p = frame.toLocal(point)
        return p.z <= fit.linear && p.x * sin(sweep) + p.z * cos(sweep) >= -fit.linear
    }

    // At the bore radius plus one wall the inset cone rises by the radial shift and the cone's normal offset.
    private fun section(radius: Double, slope: Double, depth: Double): Profile {
        val scale = hypot(1.0, slope)
        val start = radius - wall / scale
        val end = radius + wall
        val a = Vec2(start, wall * slope / scale)
        val b = Vec2(end, wall * (1.0 + scale) / slope)
        return Profile.polygon(listOf(Vec2(start, -depth), Vec2(end, -depth), b, a))
    }

    companion object {
        fun isTip(face: Face): Boolean {
            val triangle = 3
            return !face.forward && face.loops.size == 1 && face.edges.size == triangle
        }
    }
}
