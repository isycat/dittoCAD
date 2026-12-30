package dittocad.kernel.construct

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

// A line between tangent walls can end at a bend in a fillet or at the cap of a single band.
internal class RollingContacts(
    private val full: Body,
    private val result: Body,
    private val bands: Set<Face>,
    private val tolerance: Tolerance,
) {
    private val precision get() = minOf(tolerance.linear, Tolerance.DEFAULT.linear)

    fun holds(was: Face, now: Face, edge: Edge): Boolean {
        val line = edge.curve as? Line ?: return false
        val walls = full.facesOn(edge)
        if (walls.size != 2 || walls.any { it in bands }) return false
        return listOf(edge.startVertex, edge.endVertex).any { vertex ->
            val corner = full.facesAt.getValue(vertex)
            val moving = corner.filter { it in bands }
            val joined = moving.size == 2 && was in moving && corner.size == walls.size + moving.size
            if (joined) {
                contactKept(now, vertex, line, walls) && separate(was.surface, now.surface, edge, vertex.position)
            } else {
                bands.size == 1 && was in moving && pipeEnd(was, now, edge, vertex)
            }
        }
    }

    private fun pipeEnd(was: Face, now: Face, edge: Edge, vertex: Vertex): Boolean {
        val walls = full.facesOn(edge)
        val wall = walls.singleOrNull { it.surface is Plane } ?: return false
        val bend = walls.singleOrNull { it.surface is Cylinder } ?: return false
        val cap = full.facesAt.getValue(vertex).singleOrNull { it !== was && it !in walls }
        return cap?.surface is Plane && movedCorner(was, now, vertex)?.let { moved ->
            val line = edge.curve as Line
            val held = line.point(line.parameter(moved)).distanceTo(moved) <= precision
            val plane = wall.surface as Plane
            val side = sideOf(was.surface, plane, edge, vertex.position)
            val same = side != null && side == sideOf(now.surface, plane, edge, moved)
            val smooth = tangent(wall, bend, vertex.position) && tangent(wall, bend, moved)
            held && same && smooth
        } == true
    }

    private fun movedCorner(was: Face, now: Face, vertex: Vertex): Vec3? {
        val index = was.loops.singleOrNull()?.coedges?.indexOfFirst { it.startVertex === vertex } ?: return null
        val end = now.loops.singleOrNull()?.coedges?.getOrNull(index)?.startVertex ?: return null
        val at = result.facesAt[end].orEmpty()
        val before = full.facesAt.getValue(vertex)
        val held = before.all { side ->
            side === was || at.any { it.name == side.name && it.surface == side.surface && it.forward == side.forward }
        }
        return end.position.takeIf { held && at.size == before.size }
    }

    // Every centre lies on the offset plane. Signed distance to that plane is linear along the whole edge.
    private fun sideOf(surface: Surface, wall: Plane, edge: Edge, point: Vec3): Boolean? {
        val pipe = (surface as? Pipe)?.takeUnless { it.varies || it.radius <= precision } ?: return null
        val spine = pipe.spine as? IntersectionCurve ?: return null
        return listOf(spine.first, spine.second).let { supports ->
            val offset = supports.filterIsInstance<Plane>().singleOrNull() ?: return@let null
            val cone = supports.filterIsInstance<Cone>().singleOrNull() ?: return@let null
            val gap = offset.signedDistance(wall.frame.origin)
            val parallel = (offset.frame.z cross wall.frame.z).length <= tolerance.angular
            val fits = parallel && abs(abs(gap) - pipe.radius) <= precision
            val side = (gap > 0.0) == ((offset.frame.z dot wall.frame.z) > 0.0)
            val onWall = alongWall(edge, offset, if (gap > 0.0) pipe.radius else -pipe.radius)
            side.takeIf { fits && onWall && touchesOnce(edge.curve as Line, offset, cone, point) }
        }
    }

    private fun alongWall(edge: Edge, offset: Plane, gap: Double): Boolean {
        val points = listOf(edge.startVertex.position, edge.endVertex.position, edge.curve.point(edge.start), edge.curve.point(edge.end))
        return points.all { abs(offset.signedDistance(it) - gap) <= precision }
    }

    // Along the projected line the cone radius changes faster than the distance to the axis, so they meet only once.
    private fun touchesOnce(line: Line, offset: Plane, cone: Cone, point: Vec3): Boolean {
        val normal = offset.frame.z
        val centre = point - normal * offset.signedDistance(point)
        val direction = line.direction - normal * (normal dot line.direction)
        val rise = abs(cone.slope * (direction dot cone.frame.z))
        val across = (direction cross cone.frame.z).length
        return rise > across + tolerance.angular && abs(cone.signedDistance(centre)) <= precision
    }

    private fun contactKept(now: Face, vertex: Vertex, line: Line, walls: Collection<Face>): Boolean {
        val wall = walls.singleOrNull { it.surface is Plane } ?: return false
        val bend = walls.singleOrNull { it.surface is Cylinder } ?: return false
        return tangent(wall, bend, vertex.position) && now.edges.any { edge ->
            listOf(edge.startVertex, edge.endVertex).any { v ->
                val p = v.position
                val at = result.facesAt.getValue(v)
                val held = walls.all { side -> at.any { it.name == side.name && it.surface == side.surface && it.forward == side.forward } }
                held && line.point(line.parameter(p)).distanceTo(p) <= tolerance.linear && tangent(wall, bend, p)
            }
        }
    }

    private fun tangent(wall: Face, bend: Face, point: Vec3): Boolean {
        if (abs(wall.surface.signedDistance(point)) > tolerance.linear || abs(bend.surface.signedDistance(point)) > tolerance.linear) {
            return false
        }
        val n = wall.normalAt(point)
        val m = bend.normalAt(point)
        return (n dot m) > 0.0 && (n cross m).length <= tolerance.angular
    }

    // One plane separates the entire segment from each rolling surface. Centres and radii vary linearly.
    private fun separate(first: Surface, last: Surface, edge: Edge, at: Vec3): Boolean {
        val normal = when {
            first is Cylinder && last is Cylinder && first.frame.z == last.frame.z -> {
                val across = first.frame.z cross (edge.endVertex.position - edge.startVertex.position)
                val n = across.takeIf { it.length > tolerance.linear }?.normalized() ?: return false
                if (((at - first.frame.origin) dot n) > 0.0) n else -n
            }
            first is Torus && last is Torus -> (at - first.frame.origin).normalized()
            else -> return false
        }
        return listOf(edge.startVertex.position, edge.endVertex.position).all { p ->
            beyond(first, normal, p) && beyond(last, normal, p)
        }
    }

    private fun beyond(surface: Surface, normal: Vec3, p: Vec3) = when (surface) {
        is Cylinder -> ((p - surface.frame.origin) dot normal) >= surface.radius - tolerance.linear
        is Torus -> ((p - surface.frame.origin) dot normal) >= surface.major + surface.minor - tolerance.linear
        else -> false
    }
}
