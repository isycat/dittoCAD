package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops

internal class ToothRim private constructor(
    private val arc: Coedge,
    private val first: Coedge,
    val middle: Coedge,
    private val last: Coedge,
) {
    fun front(cap: Face, rising: Coedge, falling: Coedge) = replaced(cap, listOf(first, rising, falling, last))

    fun shelf(flat: Face) = replaced(flat, listOf(last.reversed(), middle.reversed(), first.reversed()))

    private fun replaced(face: Face, path: List<Coedge>): Face {
        val loops = face.loops.map { loop ->
            Loop(loop.coedges.flatMap { if (it.edge === arc.edge) path else listOf(it) })
        }
        return face.withLoops(loops)
    }

    companion object {
        fun split(arc: Coedge, d: Vertex, e: Vertex, fit: Tolerance): ToothRim? {
            val circle = arc.edge.curve as? Circle ?: return null
            val edge = arc.edge
            val forward = arc.forward
            val first = if (forward) d else e
            val last = if (forward) e else d
            fun position(v: Vertex) = wrapped(circle.parameter(v.position), edge.start, circle.period)
            val u = position(first)
            val v = position(last)
            if (u <= edge.start || u >= v || v >= edge.end) return null
            val error = maxOf(circle.point(u).distanceTo(first.position), circle.point(v).distanceTo(last.position))
            if (error > fit.linear) return null
            val before = Coedge(Edge(circle, edge.start, u, edge.startVertex, first), forward)
            val middle = Coedge(Edge(circle, u, v, first, last), forward)
            val after = Coedge(Edge(circle, v, edge.end, last, edge.endVertex), forward)
            return if (forward) ToothRim(arc, before, middle, after) else ToothRim(arc, after, middle, before)
        }
    }
}
