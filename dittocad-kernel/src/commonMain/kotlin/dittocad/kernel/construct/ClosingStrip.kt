package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

internal class ClosingStrip(
    private val body: Body,
    private val tolerance: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    fun moved(name: FaceName, distance: Double): Body? {
        val face = body.faceCalled(name) ?: return null
        val cylinder = face.surface as? Cylinder ?: return null
        val target = cylinder.radius + if (face.forward) distance else -distance
        return if (target < cylinder.radius && face.loops.size == 1) close(face, cylinder, target, distance > 0.0) else null
    }

    private fun close(face: Face, cylinder: Cylinder, target: Double, out: Boolean): Body? {
        val ends = face.edges.filter { it.curve is Circle }
        val rails = face.edges.filter { it.curve is Line }
        val local = tolerance.over(body)
        val walls = walls(face, ends, rails) ?: return null
        val flanks = rails.map { walls.getValue(it) }
        val meeting = Meeting(cylinder, flanks.first(), flanks.last(), target, local)
        val tips = meeting.tips(ends) ?: return null
        val separate = tips.values.first().position.distanceTo(tips.values.last().position) > local.linear
        return if (separate && rails.all { extends(walls.getValue(it), it, tips.values.first()) }) {
            val patch = Patch(tips)
            val changed = walls.entries.associate { (edge, wall) -> wall to patch.replace(wall, edge) }
            CrossingWalls(body, face, local).join(emptyList(), emptyList(), changed, out)
        } else {
            null
        }
    }

    private fun walls(face: Face, ends: List<Edge>, rails: List<Edge>): Map<Edge, Face>? {
        if (ends.size != 2 || rails.size != 2 || face.edges.size != ends.size + rails.size) return null
        val walls = face.edges.associateWith { edge ->
            neighbours(edge).singleOrNull { it !== face && it.surface is Plane } ?: return null
        }
        return walls.takeIf { it.values.toSet().size == it.size }
    }

    private fun extends(face: Face, rail: Edge, tip: Vertex): Boolean {
        val use = face.loops.flatMap { it.coedges }.singleOrNull { it.edge === rail } ?: return false
        val along = use.endVertex.position - use.startVertex.position
        val outward = along cross face.normalAt(rail.midpoint)
        return ((tip.position - rail.midpoint) dot outward) > 0.0
    }

    private class Meeting(
        private val cylinder: Cylinder,
        first: Face,
        second: Face,
        private val target: Double,
        private val tolerance: Tolerance,
    ) {
        private val axis = cylinder.frame.z
        private val a = first.surface as Plane
        private val b = second.surface as Plane
        private val along = axis cross a.frame.z
        private val rate = along dot b.frame.z

        fun tips(ends: List<Edge>): Map<Edge, Vertex>? = ends.associateWith { tip(it) ?: return null }

        private fun tip(edge: Edge): Vertex? {
            val arc = edge.curve as Circle
            if (edge.end - edge.start >= PI || abs(rate) <= tolerance.angular) return null
            if (abs(axis dot a.frame.z) > tolerance.angular || abs(axis dot b.frame.z) > tolerance.angular) return null
            val centre = arc.frame.origin
            val foot = centre - a.frame.z * a.signedDistance(centre)
            val point = foot - along * (b.signedDistance(foot) / rate)
            return point.takeIf { reached(edge, centre, it) }?.let(::Vertex)
        }

        private fun reached(edge: Edge, centre: Vec3, point: Vec3): Boolean {
            // Both rail ends must approach the meeting along the decreasing-radius branch.
            val radial = point - centre
            val radius = radial.length
            val at = edge.parameterOf(point)
            val inside = at > edge.start && at < edge.end
            val crossed = radius > tolerance.linear && radius >= target && radius < cylinder.radius
            val ends = listOf(edge.startVertex, edge.endVertex)
            return inside && crossed && ends.all { ((it.position - point) dot radial) > 0.0 }
        }
    }

    private class Patch(tips: Map<Edge, Vertex>) {
        private val links = tips.flatMap { (edge, tip) ->
            listOf(edge.startVertex, edge.endVertex).map { it to line(it, tip) }
        }.toMap()
        private val ridge = line(tips.values.first(), tips.values.last())

        fun replace(wall: Face, edge: Edge): Face = wall.withLoops(
            wall.loops.map { loop -> Loop(loop.coedges.flatMap { if (it.edge === edge) path(it) else listOf(it) }) },
        )

        private fun path(use: Coedge): List<Coedge> {
            val start = links.getValue(use.startVertex)
            val end = links.getValue(use.endVertex)
            val middle = if (start.endVertex === end.endVertex) {
                emptyList()
            } else {
                listOf(Coedge(ridge, start.endVertex === ridge.startVertex))
            }
            return listOf(Coedge(start, true)) + middle + Coedge(end, false)
        }

        private fun line(a: Vertex, b: Vertex): Edge {
            val delta = b.position - a.position
            return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
        }
    }
}
