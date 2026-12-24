package dittocad.kernel.construct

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
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

internal class ChannelEnd(private val body: Body, private val open: Set<FaceName>, private val wall: Double, private val fit: Tolerance) {
    fun tool(end: Face, name: String, incident: (Edge) -> List<Face> = body::facesOn): Body? {
        if (end.surface !is Plane || end.loops.size != 1) return null
        val (lines, arcs) = end.edges.partition { it.curve is Line }
        if (lines.size != 2 || arcs.size != 2 || arcs.any { it.curve !is Circle }) return null
        val sides = end.edges.associateWith { edge -> incident(edge).singleOrNull { it !== end && it.name !in open } ?: return null }
        return built(end, name, lines, arcs, sides)
    }

    private fun built(end: Face, name: String, lines: List<Edge>, arcs: List<Edge>, sides: Map<Edge, Face>): Body? {
        val flats = lines.map { sides.getValue(it) }
        if (flats.any { it.surface !is Plane }) return null
        val up = flats.first().normalAtMiddleOf(lines.first())
        val aligned = (up - flats.last().normalAtMiddleOf(lines.last())).length <= fit.angular
        val normal = end.normalAtMiddleOf(lines.first())
        return if (aligned && abs(normal dot up) <= fit.angular && arcs.all { follows(it, sides.getValue(it), normal) }) {
            val face = section(lines.sortedBy { it.midpoint dot up }, arcs, up)
            face?.let { cut(it, normal, name, sides.values + end) }
        } else {
            null
        }
    }

    private fun follows(edge: Edge, side: Face, normal: Vec3): Boolean {
        val cylinder = side.surface as? Cylinder ?: return false
        val arc = edge.curve as Circle
        val square = (cylinder.frame.z cross normal).length <= fit.angular && (arc.frame.z cross normal).length <= fit.angular
        val matches = cylinder.frame.offAxis(arc.frame.origin) <= fit.linear && abs(cylinder.radius - arc.radius) <= fit.linear
        return !side.forward && square && matches && abs(edge.end - edge.start) < PI
    }

    private class Section(val frame: Frame, val profile: Profile)

    private fun section(lines: List<Edge>, arcs: List<Edge>, up: Vec3): Section? {
        val (low, high) = lines
        val height = (high.midpoint - low.midpoint) dot up
        val floor = listOf(low.startVertex, low.endVertex)
        val sides = arcs.mapNotNull { edge ->
            val start = floor.singleOrNull { it === edge.startVertex || it === edge.endVertex } ?: return@mapNotNull null
            val stop = if (edge.startVertex === start) edge.endVertex else edge.startVertex
            Side(edge.curve as Circle, start.position, stop.position)
        }
        val left = sides.singleOrNull { it.tangent(up, fit) }
        if (left == null || sides.size != arcs.size) return null
        val right = sides.single { it !== left }
        val across = right.foot - left.foot
        val axis = across cross up
        if (axis.length <= fit.linear || height <= wall + fit.linear) return null
        val frame = Frame(left.foot, up cross axis.normalized(), up)
        return profile(frame, left, right, height)?.let { Section(frame, it) }
    }

    private class Side(val circle: Circle, val foot: Vec3, val top: Vec3) {
        fun tangent(up: Vec3, fit: Tolerance) = (foot + up * circle.radius).distanceTo(circle.frame.origin) <= fit.linear
    }

    // The lower plane remains tangent to its fillet. Both arcs stay on the same side of their axes.
    private fun profile(frame: Frame, left: Side, right: Side, height: Double): Profile? {
        val r = left.circle.radius
        val q = frame.toLocal(right.circle.frame.origin)
        if (r < height || q.y < height || frame.toLocal(left.top).x >= -fit.linear) return null
        val exposed = listOf(right.foot, right.top).all { frame.toLocal(it).x < q.x - fit.linear }
        val far = right.circle.radius + wall
        val rise = q.y + wall
        if (!exposed || far <= rise + fit.linear) return null
        val start = Vec2(0.0, -wall)
        val b = Vec2(q.x - sqrt((far - rise) * (far + rise)), -wall)
        val d = rise - height
        val c = Vec2(q.x - sqrt((far - d) * (far + d)), height - wall)
        val e = Vec2(-sqrt(height * (2 * (r + wall) - height)), height - wall)
        val path = listOf(
            Segment.LineTo(b),
            Segment.ArcTo(c, Vec2(q.x, q.y), false),
            Segment.LineTo(e),
            Segment.ArcTo(start, Vec2(0.0, r), true),
        )
        return Profile(ProfileLoop.Path(start, path)).takeIf { c.x > fit.linear }
    }

    private fun cut(section: Section, normal: Vec3, name: String, local: Collection<Face>): Body? {
        val distance = -wall * sign(normal dot section.frame.z)
        val tool = Prisms.of(section.frame, section.profile, distance, name, fit).orNull() ?: return null
        return tool.takeIf { body.facesMeeting(tool.bounds, fit.linear).all { it in local } }
    }
}
