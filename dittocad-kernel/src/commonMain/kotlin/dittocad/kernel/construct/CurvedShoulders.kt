package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesMeeting
import kotlin.math.abs
import kotlin.math.sqrt

internal class CurvedShoulders(private val wall: Double, private val fit: Tolerance) {
    class Cut(val core: Body, val floor: Face, val tool: Body)

    fun opening(slot: Face, tube: Cylinder, incident: (Edge) -> List<Face>, name: String, hollow: () -> Body?): Cut? {
        val frame = rails(slot, tube, incident) ?: return null
        return hollow()?.let { core ->
            val floor = core.facesMeeting(slot.bounds, wall + fit.linear).singleOrNull { face ->
                val inner = face.surface as? Cylinder
                inner != null && coaxial(inner, tube) && covers(face, inner, frame)
            } ?: return null
            val tool = tool(frame, tube, name, core.facesBeside(floor))
            tool?.let { Cut(core, floor, it) }
        }
    }

    fun tool(frame: Frame, tube: Cylinder, name: String, neighbours: Set<Face>): Body? =
        profile(neighbours, frame, tube.radius)?.let { sector(it, tube, frame, name) }

    private fun coaxial(inner: Cylinder, tube: Cylinder): Boolean =
        abs(inner.radius + wall - tube.radius) <= fit.linear && inner.frame.offAxis(tube.frame.origin) <= fit.linear &&
            (inner.frame.z cross tube.frame.z).length <= fit.angular

    private fun covers(face: Face, inner: Cylinder, frame: Frame): Boolean {
        if (!face.forward || face.loops.size != 1) return false
        val rails = face.edges.filter { it.curve is Line }.map { inner.normal(inner.parameters(it.midpoint)) }
        return rails.size == 2 && rails.any { (it - frame.x).length <= fit.angular } &&
            rails.any { (it + frame.z).length <= fit.angular }
    }

    private fun rails(slot: Face, tube: Cylinder, incident: (Edge) -> List<Face>): Frame? {
        val adjacent = slot.edges.mapNotNull { edge -> incident(edge).singleOrNull { it !== slot } }.toSet()
        if (adjacent.size != slot.edges.size || !roundedEnds(adjacent)) return null
        val lines = slot.edges.filter { it.curve is Line }
        val arcs = slot.edges.filter { it.curve is Circle }
        if (lines.size != 2 || arcs.size != 2 || !lines.all { smooth(it, slot, incident) }) return null

        fun byArc(p: Vertex): Boolean = arcs.any { it.startVertex === p || it.endVertex === p }

        val flat = lines.singleOrNull { byArc(it.startVertex) && byArc(it.endVertex) }
        return flat?.let {
            val other = lines.single { line -> line !== it }
            val x = tube.normal(tube.parameters(it.midpoint))
            val out = tube.normal(tube.parameters(other.midpoint))
            val between = arcs.all { arc ->
                val radial = tube.normal(tube.parameters(arc.midpoint))
                (x dot radial) > 0.0 && (out dot radial) > 0.0
            }
            if (between && abs(x dot out) <= fit.angular) Frame(tube.frame.origin, x, (x cross out).normalized()) else null
        }
    }

    private fun smooth(edge: Edge, slot: Face, incident: (Edge) -> List<Face>): Boolean {
        val side = incident(edge).singleOrNull { it.surface is Plane } ?: return false
        return (slot.normalAtMiddleOf(edge) - side.normalAtMiddleOf(edge)).length <= fit.angular
    }

    private fun roundedEnds(adjacent: Set<Face>): Boolean {
        val ends = adjacent.filter { it.surface is Torus }
        val rolls = ends.size == 2 && ends.all { it.forward && (it.surface as Torus).minor < wall }
        return rolls && adjacent.count { it.surface is BSplineSurface } == 2
    }

    private class End(val centre: Vec2, val atRail: Vec2, val atPlane: Vec2)

    // Each transverse cylinder runs tangent to a plane and stops at the radial side of the opening.
    private fun end(frame: Frame, support: Cylinder, radius: Double, sign: Double): End? {
        val axis = support.frame
        if ((axis.z cross frame.z).length > fit.angular) return null
        val delta = axis.origin - frame.origin
        val x = delta dot frame.x
        val y = delta dot frame.y
        val r = support.radius
        if (x <= fit.linear || x >= minOf(radius - wall, r) - fit.linear) return null
        val reach = sqrt((r - x) * (r + x))
        return End(Vec2(x, y), Vec2(0.0, y - sign * reach), Vec2(x, y - sign * r))
    }

    private fun profile(neighbours: Set<Face>, frame: Frame, radius: Double): Profile? {
        val tubes = neighbours.filter { !it.forward }.mapNotNull { it.surface as? Cylinder }
            .sortedBy { it.frame.origin dot frame.y }
        val pair = tubes.takeIf { it.size == 2 } ?: return null
        val low = end(frame, pair.first(), radius, -1.0)
        val high = end(frame, pair.last(), radius, 1.0)
        if (low == null || high == null) return null
        val planes = neighbours.mapNotNull { it.surface as? Plane }
        val tangent = listOf(low, high).all { stop -> planes.any { matches(it, frame, stop) } }
        return if (tangent && low.atPlane.y < high.atPlane.y - fit.linear) outline(low, high, radius + wall) else null
    }

    private fun outline(low: End, high: End, width: Double): Profile {
        val path = listOf(
            Segment.ArcTo(low.atPlane, low.centre, false),
            Segment.LineTo(Vec2(width, low.atPlane.y)),
            Segment.LineTo(Vec2(width, high.atPlane.y)),
            Segment.LineTo(high.atPlane),
            Segment.ArcTo(high.atRail, high.centre, false),
            Segment.LineTo(low.atRail),
        )
        return Profile(ProfileLoop.Path(low.atRail, path))
    }

    private fun matches(plane: Plane, frame: Frame, end: End): Boolean = (plane.frame.z cross frame.y).length <= fit.angular &&
        abs(plane.signedDistance(frame.origin + frame.y * end.atPlane.y)) <= fit.linear

    private fun sector(section: Profile, tube: Cylinder, frame: Frame, name: String): Body? {
        val width = tube.radius + wall
        val base = frame.copy(origin = frame.origin - frame.z * width)
        return Solids.extrude(section, base, width, "$name.ends", fit).orNull()?.let { trim(it, tube, frame, name) }
    }

    private fun trim(blank: Body, tube: Cylinder, frame: Frame, name: String): Body? {
        val y = frame.y
        val low = -blank.bounds.reachAlong(frame.origin, -y) - wall
        val high = blank.bounds.reachAlong(frame.origin, y) + wall
        val axis = Frame(frame.origin + y * low, frame.z, frame.x)
        val inside = Solids.cylinder(tube.radius - wall, high - low, "$name.inside", axis, fit).orNull() ?: return null
        val outside = Solids.cylinder(tube.radius, high - low, "$name.outside", axis, fit).orNull() ?: return null
        return cutCavity(blank, inside, fit)?.let { Booleans.intersect(it, outside, fit).orNull() }
    }
}
