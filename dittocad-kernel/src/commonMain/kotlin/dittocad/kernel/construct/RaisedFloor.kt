package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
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
import kotlin.math.abs
import kotlin.math.sqrt

// When both walls disappear, the raised land still starts at the contact circle of its round.
class RaisedFloor private constructor(
    private val source: Body,
    private val moved: Body,
    private val floor: Face,
    walls: List<Shoulder>,
    private val by: Vec3,
    private val fit: Tolerance,
) {
    private val inner = walls.first()
    private val outer = walls.last()

    companion object {
        fun of(before: Body, after: Body, floor: Face, tolerance: Tolerance, users: (Edge) -> List<Face> = before::facesOn): RaisedFloor? {
            if (floor.surface !is Plane || floor.loops.size != 2) return null
            val top = after.faceNamed(floor.name)?.takeIf { it !== floor && it.surface is Plane } ?: return null
            val fit = tolerance.over(before)
            val walls = floor.loops.mapNotNull { loop ->
                loop.coedges.singleOrNull()?.let { Shoulder.of(floor, it, fit, users) }
            }.sortedBy { it.circle.radius }
            val by = if (walls.size == 2) lift(floor, top, walls, fit, after) else null
            return by?.let { RaisedFloor(before, after, floor, walls, it, fit) }
        }

        private fun lift(floor: Face, top: Face, walls: List<Shoulder>, fit: Tolerance, after: Body): Vec3? {
            val (inner, outer) = walls
            if (!inner.wall.forward || outer.wall.forward || after.facesAnswering(outer.wall.name).isNotEmpty()) return null
            val centre = outer.circle.frame.origin
            val axis = floor.normalAt(centre)
            val cap = top.edges.mapNotNull { it.curve as? Circle }.maxByOrNull { it.radius } ?: return null
            val delta = cap.frame.origin - centre
            val h = delta dot axis
            val same = (delta - axis * h).length <= fit.linear && inner.circle.frame.origin.distanceTo(centre) <= fit.linear
            val parallel = (axis - top.normalAt(centre)).length <= fit.angular
            return (axis * h).takeIf { parallel && same && walls.all { side -> h > side.height + fit.linear } }
        }
    }

    fun supports(body: Body, wall: FaceName) = body === moved && wall == outer.wall.name

    fun rounded(body: Body, wall: FaceName, radius: Double, name: String): Body? {
        val major = outer.circle.radius - radius
        val reaches = radius > outer.height + fit.linear && major > maxOf(inner.circle.radius, radius) + fit.linear
        return if (reaches && supports(body, wall)) {
            outcomeOf { build(major, radius, name) }.orNull()?.takeIf { BodyCheck.soundSince(it, listOf(source), fit) }
        } else {
            null
        }
    }

    private fun build(major: Double, radius: Double, name: String): Body {
        val arc = outer.circle
        val normal = by.normalized()
        val base = outer.foot.resized(major)
        val top = base.resized(major, by)
        val bore = inner.foot.resized(inner.circle.radius, by)
        val cap = floor.loops.map { loop -> ring(if (loop.coedges.single() === inner.foot) bore else top) }
        val lifted = Face(floor.surface.transformed(Transform.translation(by)), floor.forward, cap, floor.name, floor.origins)
        val tube = inner.turned(bore)
        val index = floor.loops.indexOfFirst { it.coedges.single() === outer.foot }
        val rim = listOf(ring(base), ring(top.reversed()))
        val ledge = Face(Cylinder(arc.frame, major), true, rim, FaceName("${floor.name}~step$index"))
        val h = outer.height
        val end = outer.lip.resized(major + sqrt(h * (2 * radius - h)))
        val surface = Torus(arc.frame.copy(origin = arc.frame.origin + normal * radius), major, radius)
        val names = listOf(outer.wall.name.value, floor.name.value).sorted()
        val blend = FaceName(names.joinToString("|", "$name[", "]"))
        val fillet = Face(surface, false, listOf(ring(base.reversed()), ring(end)), blend)
        val replaced = mapOf(
            floor to listOf(lifted),
            inner.wall to listOf(tube),
            outer.wall to emptyList(),
            outer.support to listOf(outer.trimmed(end)),
        )
        return carriedBody(source, replaced, listOf(ledge, fillet))
    }

    private class Shoulder(val foot: Coedge, val wall: Face, val lip: Coedge, val support: Face, val height: Double) {
        val circle = foot.edge.curve as Circle

        companion object {
            fun of(floor: Face, foot: Coedge, fit: Tolerance, users: (Edge) -> List<Face>): Shoulder? {
                val wall = users(foot.edge).singleOrNull { it !== floor && it.surface is Cylinder } ?: return null
                val lip = opposite(wall, foot) ?: return null
                val support = users(lip.edge).singleOrNull { it !== wall && it.surface is Plane }
                return support?.let { face ->
                    span(foot.edge, lip.edge, floor, face, fit)?.let { height -> Shoulder(foot, wall, lip, face, height) }
                }
            }

            private fun opposite(wall: Face, foot: Coedge): Coedge? {
                val ends = wall.loops.takeIf { it.size == 2 }?.map { it.coedges.singleOrNull() ?: return null }
                return ends?.singleOrNull { it.edge !== foot.edge }
            }

            private fun span(base: Edge, end: Edge, floor: Face, support: Face, fit: Tolerance): Double? {
                val arc = (base.curve as? Circle)?.takeIf { base.isClosed } ?: return null
                val other = (end.curve as? Circle)?.takeIf { end.isClosed } ?: return null
                val normal = floor.normalAt(arc.frame.origin)
                val span = other.frame.origin - arc.frame.origin
                val height = span dot normal
                val parallel = (arc.frame.z cross normal).length <= fit.angular &&
                    (support.normalAt(other.frame.origin) - normal).length <= fit.angular
                val straight = abs(other.radius - arc.radius) <= fit.linear && (span - normal * height).length <= fit.linear
                return height.takeIf { parallel && straight && it > fit.linear }
            }
        }

        fun turned(top: Coedge) = Face(wall.surface, false, listOf(ring(lip), ring(top.reversed())), wall.name, wall.origins)

        fun trimmed(end: Coedge): Face {
            val loops = support.loops.map { loop ->
                if (loop.coedges.singleOrNull()?.edge === lip.edge) ring(end.reversed()) else loop
            }
            return support.withLoops(loops)
        }
    }
}

private fun ring(use: Coedge) = Loop(listOf(use))

private fun Coedge.resized(radius: Double, by: Vec3 = Vec3.ZERO): Coedge {
    val circle = edge.curve as Circle
    val curve = Circle(circle.frame.copy(origin = circle.frame.origin + by), radius)
    val point = Vertex(curve.point(edge.start))
    return Coedge(Edge(curve, edge.start, edge.end, point, point), forward)
}
