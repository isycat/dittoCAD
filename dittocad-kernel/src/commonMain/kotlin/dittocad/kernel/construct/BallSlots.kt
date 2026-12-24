package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.facesMeeting
import kotlin.math.abs

internal class BallSlots(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    private fun mate(face: Face, edge: Edge) = incident(edge).singleOrNull { it !== face }

    private fun tangent(face: Face, edge: Edge): Boolean {
        val rim = edge.curve as? Circle ?: return false
        val other = mate(face, edge) ?: return false
        val torus = other.surface as? Torus ?: return false
        val coaxial = torus.frame.offAxis(rim.frame.origin) <= fit.linear && (torus.frame.z cross rim.frame.z).length <= fit.angular
        val same = (face.normalAtMiddleOf(edge) - other.normalAtMiddleOf(edge)).length <= fit.angular
        return coaxial && same && other.name !in open
    }

    fun followsRound(plane: Face, loop: Loop): Boolean {
        val edge = loop.coedges.singleOrNull()?.edge ?: return false
        if (!edge.isClosed || !tangent(plane, edge)) return false
        val outside = plane.loops.singleOrNull { it !== loop }?.coedges?.singleOrNull()?.edge ?: return false
        val ball = mate(plane, outside) ?: return false
        val sphere = ball.surface as? Sphere ?: return false
        val rim = edge.curve as Circle
        return outside.isClosed && ball.forward && ball.name !in open && rim.frame.offAxis(sphere.frame.origin) <= fit.linear
    }

    // A tangent neck limits the spherical wall even when other cuts leave transverse loops on the ball.
    fun neck(face: Face): Coedge? {
        if (face.surface !is Sphere) return null
        if (!face.forward || face.name in open || face.loops.size < 2) return null
        return face.loops.mapNotNull { it.coedges.singleOrNull() }.singleOrNull { it.edge.isClosed && tangent(face, it.edge) }
    }

    private class End(val face: Face, val height: Double)

    private fun end(slot: Face, edge: Edge, cylinder: Cylinder, thickness: Double): End? {
        val arc = edge.curve as? Circle ?: return null
        val side = mate(slot, edge)?.takeIf { it.surface is Plane } ?: return null
        val axis = cylinder.frame.z
        val normal = side.normalAtMiddleOf(edge)
        val aligned = (axis cross normal).length <= fit.angular && cylinder.frame.offAxis(arc.frame.origin) <= fit.linear
        if (!aligned || abs(arc.radius - cylinder.radius) > fit.linear) return null
        val shift = if (side.name in open) 0.0 else thickness * (normal dot axis)
        return End(side, ((arc.frame.origin - cylinder.frame.origin) dot axis) - shift)
    }

    fun wall(body: Body, face: Face, thickness: Double): Pair<List<Face>, Body>? {
        if (open.isEmpty() && (face.surface is Cone || face.surface is Sphere)) return BallEnd(body, thickness, fit).wall(face)
        val cylinder = face.surface as? Cylinder ?: return null
        val ends = ends(face, cylinder, thickness) ?: return null
        val ball = body.facesBeside(face).singleOrNull { it.surface is Sphere } ?: return null
        val rim = neck(ball) ?: return null
        val neck = mate(ball, rim.edge) ?: return null
        val sides = ends.map { it.face }
        val slots = sharedWalls(body, face, sides, ball) ?: return null
        val tool = tool(cylinder, ends, thickness) ?: return null
        val local = body.facesBeside(ball) + body.facesBeside(neck) + ball
        val cut = when {
            body.facesMeeting(tool.bounds, fit.linear).any { it !in local } -> null
            sides.any { it.name in open } -> clipped(tool, ball.surface as Sphere, cylinder.frame, thickness)
            else -> tool
        }
        return cut?.let { slots to it }
    }

    private fun ends(face: Face, cylinder: Cylinder, thickness: Double): List<End>? {
        if (face.forward || face.name in open || face.edges.any { it.isClosed }) return null
        val ends = face.edges.mapNotNull { end(face, it, cylinder, thickness) }.sortedBy { it.height }
        return ends.takeIf { it.size == 2 && it.first().height + fit.linear < it.last().height }
    }

    private fun sharedWalls(body: Body, face: Face, sides: List<Face>, ball: Face): List<Face>? {
        val slots = body.facesBeside(sides.first()).filter { it.surface == face.surface && !it.forward }
        val required = sides + ball
        return slots.takeIf { face in slots && slots.all { it.name !in open && body.facesBeside(it).containsAll(required) } }
    }

    private fun tool(cylinder: Cylinder, ends: List<End>, thickness: Double): Body? {
        val frame = cylinder.frame.copy(origin = cylinder.frame.origin + cylinder.frame.z * ends.first().height)
        val height = ends.last().height - ends.first().height
        return Solids.extrude(Profile.circle(cylinder.radius + thickness), frame, height, "shell.slot", fit).orNull()
    }

    // At an opening the slot stops on the displaced ball, leaving the neck beyond their tangent circle intact.
    private fun clipped(disk: Body, sphere: Sphere, frame: Frame, thickness: Double): Body? {
        val r = sphere.radius - thickness
        if (r <= fit.linear) return null
        val start = Vec2(0.0, -r)
        val arc = Segment.ArcTo(Vec2(0.0, r), Vec2(0.0, 0.0), true)
        val profile = Profile(ProfileLoop.Path(start, listOf(arc, Segment.LineTo(start))))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val plane = Frame(sphere.frame.origin, frame.x, frame.z)
        val ball = Solids.revolve(profile, plane, axis, TWO_PI, "shell.ball", fit).orNull() ?: return null
        return Booleans.intersect(disk, ball, fit).orNull()
    }
}
