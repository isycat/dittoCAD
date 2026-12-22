package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

internal class TaperedRims(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    class Section(val profile: Profile, val start: Double, val sweep: Double)

    private class Rim(val edge: Edge, val circle: Circle, val cone: Cone) {
        val use = Coedge(edge, (circle.frame.z dot cone.frame.z) > 0.0)
        val sweep = edge.end - edge.start
        val radius = circle.radius
        val height = (circle.frame.origin - cone.frame.origin) dot cone.frame.z
        val start get() = if (edge.isClosed) 0.0 else cone.parameters(use.startVertex.position).x
        val radial get() = (use.startVertex.position - circle.frame.origin).normalized()
    }

    fun section(wall: Face, thickness: Double): Section? {
        val cone = wall.surface as? Cone ?: return null
        val pair = ends(wall, cone) ?: return null
        val (neck, lip) = pair
        val tube = incident(neck.edge).singleOrNull { it !== wall }?.takeIf { it.forward == wall.forward }
        val offset = if (wall.forward) -thickness else thickness
        return tube?.let { section(it, neck, lip, offset) }
    }

    private fun section(tube: Face, neck: Rim, lip: Rim, offset: Double): Section? {
        val cone = neck.cone
        val shaft = tube.surface as? Cylinder ?: return null
        val other = rims(tube, cone)?.singleOrNull { it.edge !== neck.edge } ?: return null
        val aligned = (shaft.frame.z cross cone.frame.z).length <= fit.angular
        val closed = tube.name !in open && aligned && coaxial(shaft, neck.circle, other.circle)
        val join = neck.height + (shaft.radius - (cone.radius + cone.slope * neck.height)) / cone.slope
        val held = abs(join - neck.height) <= fit.linear && abs(join - lip.height) > fit.linear
        val cut = if (closed && held) profile(cone, shaft.radius, join to lip.height, offset, other.height) else null
        return cut?.let { Section(it, neck.start, neck.sweep) }
    }

    private fun profile(cone: Cone, r: Double, heights: Pair<Double, Double>, thickness: Double, limit: Double): Profile? {
        val (join, end) = heights
        val scale = hypot(1.0, cone.slope)
        // The cone grows by thickness times scale at fixed height. The difference over slope gives the axial shift.
        val start = join - thickness * cone.slope / (scale + 1.0)
        if ((start - limit) * sign(cone.slope * thickness) <= fit.linear) return null
        val mouth = cone.radius + cone.slope * end
        if (mouth + thickness * scale <= fit.linear) return null
        val outline = listOf(
            Vec2(r, start),
            Vec2(r + thickness, start),
            Vec2(mouth + thickness * scale, end),
            Vec2(mouth, end),
            Vec2(r, join),
        )
        return Profile.polygon(if (start < end) outline else outline.asReversed())
    }

    private fun ends(wall: Face, cone: Cone): Pair<Rim, Rim>? {
        if (abs(cone.slope) <= fit.angular) return null
        val rims = rims(wall, cone)?.sortedBy { it.radius } ?: return null
        val (neck, lip) = if (wall.forward) rims.asReversed() else rims
        val top = incident(lip.edge).singleOrNull { it !== wall }
        val span = (lip.height - neck.height) * cone.slope
        val atNeck = cone.radius + cone.slope * neck.height
        val radii = abs(span - (lip.radius - neck.radius)) <= fit.linear && abs(atNeck - neck.radius) <= fit.linear
        val fits = radii && abs(span) > fit.linear
        return (neck to lip).takeIf { fits && top != null && opens(top, lip.edge, cone, span) }
    }

    private fun opens(top: Face, mouth: Edge, cone: Cone, span: Double): Boolean {
        val outward = top.normalAtMiddleOf(mouth)
        return top.name in open && top.surface is Plane && (outward cross cone.frame.z).length <= fit.angular &&
            (outward dot cone.frame.z) * cone.slope * span > 0.0
    }

    private fun coaxial(shaft: Cylinder, neck: Circle, other: Circle): Boolean = listOf(neck, other).all { rim ->
        val offset = shaft.frame.origin - rim.frame.origin
        abs(shaft.radius - rim.radius) <= fit.linear && (offset cross shaft.frame.z).length <= fit.linear
    }

    private fun rims(wall: Face, cone: Cone): List<Rim>? {
        val rims = wall.edges.mapNotNull { edge -> circle(edge, cone)?.let { Rim(edge, it, cone) } }
        if (rims.size != 2) return null
        val (a, b) = rims
        val sides = wall.edges.filter { it !== a.edge && it !== b.edge }
        val complete = a.edge.isClosed && b.edge.isClosed && sides.isEmpty()
        return rims.takeIf { complete || sector(wall, a, b, sides) }
    }

    // Both arcs of a sector end in the same pair of radial planes.
    private fun sector(wall: Face, a: Rim, b: Rim, sides: List<Edge>): Boolean {
        if (a.edge.isClosed || b.edge.isClosed || sides.size != 2) return false
        val radius = maxOf(a.radius, b.radius)
        val same = abs(a.sweep - b.sweep) * radius <= fit.linear && a.radial.distanceTo(b.radial) * radius <= fit.linear
        return same && sides.all { edge ->
            val neighbour = incident(edge).singleOrNull { it !== wall }
            val plane = neighbour?.surface as? Plane
            edge.curve is Line && plane != null && radialPlane(plane, a.cone)
        }
    }

    private fun radialPlane(plane: Plane, cone: Cone): Boolean =
        abs(plane.signedDistance(cone.frame.origin)) <= fit.linear && abs(plane.frame.z dot cone.frame.z) <= fit.angular

    private fun circle(edge: Edge, cone: Cone): Circle? {
        val rim = edge.curve as? Circle ?: return null
        val sweep = edge.end - edge.start
        val valid = if (edge.isClosed) abs(sweep - rim.period) <= fit.angular else sweep > 0.0 && sweep < rim.period
        if (!valid) return null
        val axis = cone.frame.z
        val offset = rim.frame.origin - cone.frame.origin
        return rim.takeIf {
            (rim.frame.z cross axis).length <= fit.angular && (offset cross axis).length <= fit.linear
        }
    }
}
