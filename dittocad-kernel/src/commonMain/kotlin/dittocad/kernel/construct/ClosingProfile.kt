package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sign

internal class ClosingProfile(private val body: Body, private val face: Face, private val fit: Tolerance, private val distance: Double) {
    private class End(val a: Edge, val b: Edge) {
        val corner = a.endVertex
    }

    private fun normal(v: Vertex) = face.normalAt(v.position) * sign(distance)

    private fun intersection(edge: Edge): Vec3? {
        val a = edge.startVertex
        val b = edge.endVertex
        val ab = b.position - a.position
        val na = normal(a)
        val nb = normal(b)
        val axis = na cross nb
        val square = axis dot axis
        if (square <= fit.angular * fit.angular) return null
        val x = ((ab cross nb) dot axis) / square
        val y = ((ab cross na) dot axis) / square
        val p = a.position + na * x
        val q = b.position + nb * y
        return if (minOf(x, y) > fit.linear && p.distanceTo(q) <= fit.linear) (p + q) / 2.0 else null
    }

    // Each ray between the end normals meets the profile within the requested distance by the convex hull property.
    private fun covered(curve: BSplineCurve, p: Vec3): Boolean {
        val arms = curve.points.map { it - p }
        val from = arms.first()
        val to = arms.last()
        val axis = from cross to
        if (axis.length <= fit.angular * from.length * to.length) return false
        val inside = arms.all { r -> r.length <= abs(distance) && ((from cross r) dot axis) >= 0 && ((r cross to) dot axis) >= 0 }
        return inside && arms.zipWithNext().all { (a, b) -> ((a cross b) dot axis) > 0.0 }
    }

    private fun end(edge: Edge): End? {
        val p = intersection(edge) ?: return null
        val base = (edge.curve as BSplineCurve).between(edge.start, edge.end)
        if (!covered(base, p)) return null
        val tip = Vertex(p)
        fun rail(from: Vertex): Edge {
            val shift = p - from.position
            return Edge(Line(from.position, shift.normalized()), 0.0, shift.length, from, tip)
        }
        return End(rail(edge.startVertex), rail(edge.endVertex))
    }

    private fun cap(owner: Face, edge: Edge, posts: Map<Vertex, Edge>): Face {
        fun path(use: Coedge) = if (use.edge !== edge) {
            listOf(use)
        } else {
            listOf(Coedge(posts.getValue(use.startVertex), true), Coedge(posts.getValue(use.endVertex), false))
        }
        return owner.withLoops(owner.loops.map { Loop(it.coedges.flatMap(::path)) })
    }

    fun join(ends: Map<Coedge, Face>, sides: List<Coedge>, axis: Vec3): Body? {
        val pair = ends.keys.map { end(it.edge) ?: return null }
        val a = pair.first().corner
        val b = pair.last().corner
        val delta = b.position - a.position
        if ((delta cross axis).length > fit.linear || delta.length <= fit.linear) return null
        val seam = Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
        val posts = pair.flatMap { listOf(it.a, it.b) }.associateBy { it.startVertex }
        val panels = sides.mapIndexed { i, side ->
            val start = posts.getValue(side.startVertex)
            val along = posts.getValue(side.endVertex).endVertex.position - start.endVertex.position
            val out = along cross (start.endVertex.position - side.startVertex.position)
            val surface = Plane(Frame.fromZ(side.startVertex.position, out))
            val top = Coedge(seam, start.endVertex === a)
            NormalSteps.Strip(side, top, surface, true).panel(FaceName("${face.name.value}~step$i"), posts)
        }
        val walls = ends.entries.associate { (use, owner) -> owner to cap(owner, use.edge, posts) }
        val made = CrossingWalls(body, face, fit).join(emptyList(), panels, walls, distance > 0) ?: return null
        // At least one end of the closing seam must remain attached after trimming against other walls.
        return made.takeIf { part -> pair.any { end -> part.edgesEnding(end.corner).isNotEmpty() } }
    }
}
