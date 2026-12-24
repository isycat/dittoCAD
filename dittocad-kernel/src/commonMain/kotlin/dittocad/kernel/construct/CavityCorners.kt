package dittocad.kernel.construct

import dittocad.kernel.blend.meetingOf
import dittocad.kernel.check.SPACE_DIMENSIONS
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

internal class CavityCorners(private val ending: (Vertex) -> List<Edge>, private val incident: (Edge) -> List<Face>) {
    private class Corner(val vertex: Vertex, val parameters: Map<Edge, Double>)

    private val found = mutableMapOf<Vertex, Corner?>()
    private val trimmed = mutableMapOf<Edge, Edge>()

    fun reversed(loop: Loop): Loop = Loop(loop.coedges.asReversed().map { withTrim(it).reversed() })

    fun adjusted(loop: Loop): Loop = if (loop.coedges.any { it.edge.endGap > LOOSEST_FIT }) Loop(loop.coedges.map(::withTrim)) else loop

    private fun withTrim(use: Coedge): Coedge {
        val edge = use.edge
        if (edge.endGap <= LOOSEST_FIT) return use
        val made = trimmed.getOrPut(edge) { trim(edge) }
        return if (made === edge) use else Coedge(made, use.forward)
    }

    private fun trim(edge: Edge): Edge {
        val a = corner(edge.startVertex)
        val b = corner(edge.endVertex)
        if (a == null && b == null) return edge
        val from = a?.parameters?.getValue(edge) ?: edge.start
        val to = b?.parameters?.getValue(edge) ?: edge.end
        return Edge(edge.curve, from, to, a?.vertex ?: edge.startVertex, b?.vertex ?: edge.endVertex)
    }

    private fun corner(vertex: Vertex): Corner? {
        if (vertex !in found) found[vertex] = meeting(vertex)
        return found[vertex]
    }

    private fun meeting(vertex: Vertex): Corner? {
        val edges = ending(vertex)
        if (!edges.all { looseAt(it, vertex) }) return null
        return when (edges.size) {
            2 -> splice(vertex, edges)
            SPACE_DIMENSIONS.toInt() -> solve(vertex, edges)
            else -> null
        }
    }

    private fun splice(vertex: Vertex, edges: List<Edge>): Corner? {
        val (a, b) = edges
        val faces = incident(a)
        val shared = faces.size == 2 && incident(b).toSet() == faces.toSet()
        if (!shared || edges.any { it.end <= it.start }) return null
        val ends = edges.map { edge -> edge.curve.point(if (edge.startVertex === vertex) edge.start else edge.end) }
        val span = ends.first().distanceTo(ends.last())
        val at = vertex.position
        val t = a.curve.parameter(at).coerceIn(a.start, a.end)
        val u = b.curve.parameter(at).coerceIn(b.start, b.end)
        val corner = crossing(a, b, t, u, Double.POSITIVE_INFINITY) ?: return null
        val point = corner.vertex.position
        val near = edges.all { edge ->
            val other = if (edge.startVertex === vertex) edge.endVertex else edge.startVertex
            !looseAt(edge, other) && point.distanceTo(at) < point.distanceTo(other.position)
        }
        return corner.takeIf {
            near && point.distanceTo(at) <= span && faces.all { face ->
                val surface = face.surface
                surface.point(surface.parameters(point)).distanceTo(point) <= Tolerance.DEFAULT.linear
            }
        }
    }

    // The projected tangents must meet inside both trims, with a smaller gap at each step.
    private tailrec fun crossing(a: Edge, b: Edge, t: Double, u: Double, limit: Double): Corner? {
        val p = a.curve.point(t)
        val q = b.curve.point(u)
        val gap = p.distanceTo(q)
        if (gap <= Tolerance.DEFAULT.linear) return Corner(Vertex((p + q) / 2.0), mapOf(a to t, b to u))
        val x = a.curve.derivative(t)
        val y = b.curve.derivative(u)
        val n = x cross y
        if (gap >= limit || n.length <= Tolerance.DEFAULT.angular * x.length * y.length) return null
        val first = t + (((q - p) cross y) dot n) / (n dot n)
        val second = u + (((q - p) cross x) dot n) / (n dot n)
        return if (first in a.start..a.end && second in b.start..b.end) crossing(a, b, first, second, gap) else null
    }

    private fun solve(vertex: Vertex, edges: List<Edge>): Corner? {
        val faces = edges.flatMap(incident).distinct()
        if (faces.size != edges.size) return null
        val point = meetingOf(faces.map { it.surface }, vertex.position, Tolerance.DEFAULT) ?: return null
        val parameters = edges.associateWith { it.curve.parameter(point) }
        val ends = edges.map { it.curve.point(if (it.startVertex === vertex) it.start else it.end) }
        val span = ends.maxOf { p -> ends.maxOf { q -> p.distanceTo(q) } }
        // Keep the crossing within the diameter of the separated curve ends and on the near half of every edge.
        val close = parameters.all { (edge, t) ->
            val opposite = if (edge.startVertex === vertex) edge.endVertex else edge.startVertex
            val end = if (edge.startVertex === vertex) edge.start else edge.end
            val other = if (edge.startVertex === vertex) edge.end else edge.start
            val near = edge.curve.point(t).distanceTo(point) <= Tolerance.DEFAULT.linear
            near && abs(t - end) < abs(t - other) && point.distanceTo(vertex.position) <= span &&
                point.distanceTo(vertex.position) < point.distanceTo(opposite.position)
        }
        return if (close) Corner(Vertex(point), parameters) else null
    }

    private fun looseAt(edge: Edge, vertex: Vertex): Boolean {
        val end = if (edge.startVertex === vertex) edge.start else edge.end
        return edge.curve.period == null && vertex.position.distanceTo(edge.curve.point(end)) > LOOSEST_FIT
    }
}
