package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.parameterArea
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

internal class BoreBoundary(val row: BoreRow, val shelf: Face, private val slots: Set<Face>) {
    private val gone = slots.flatMapTo(mutableSetOf()) { it.edges }
    private val added = mutableMapOf<Face, MutableList<Edge>>()
    private val shared = mutableMapOf<Edge, Edge>()
    private val origins = mutableMapOf<Edge, Edge>()
    private val startsOnBore = mutableSetOf<Edge>()
    private val rims = mutableSetOf<Edge>()
    private val spans = mutableMapOf<Edge, MutableList<Pair<Vertex, Vertex>>>()
    private val fit = row.fit

    fun contacts(lip: BoreLip) = row.contacts(lip.plane, lip.major, shelf, gone)

    fun seam(face: Face, edge: Edge, make: (Face) -> Edge): Edge = shared.getOrPut(edge) {
        val adjacent = row.beside(face, edge)
        if (adjacent !in slots) row.missed(face)
        make(adjacent)
    }

    fun keep(face: Face, edge: Edge) {
        added.getOrPut(face) { mutableListOf() }.add(edge)
    }

    fun startOnBore(edge: Edge) {
        startsOnBore += edge
    }

    fun split(edge: Edge, a: Vertex, b: Vertex) {
        val curve = edge.curve as? Circle ?: row.missed(shelf)
        if (edge.isClosed) {
            val t = curve.parameter(a.position)
            val u = curve.parameter(b.position)
            val turn = if (u < t) u - t + 2 * PI else u - t
            val (from, to) = if (turn < PI) b to a else a to b
            val start = curve.parameter(from.position)
            val sweep = maxOf(turn, 2 * PI - turn)
            gone += edge
            retain(edge, Edge(curve, start, start + sweep, from, to))
        } else {
            val first = edge.passing(a.position, fit.linear) ?: row.missed(shelf)
            val last = edge.passing(b.position, fit.linear) ?: row.missed(shelf)
            if (abs(last - first) >= PI) row.missed(shelf)
            remaining(edge, listOf(a to b))
        }
    }

    fun lip(edge: Edge) {
        rims += edge
        keep(shelf, edge)
    }

    fun remove(edge: Edge) {
        gone += edge
    }

    fun shorten(edge: Edge, old: Vertex, to: Vertex) {
        val t = edge.passing(to.position, fit.linear) ?: row.missed(shelf)
        val short = if (old === edge.startVertex) {
            Edge(edge.curve, t, edge.end, to, edge.endVertex)
        } else {
            Edge(edge.curve, edge.start, t, edge.startVertex, to)
        }
        if (!gone.add(edge)) row.missed(shelf)
        retain(edge, short)
    }

    private fun retain(edge: Edge, short: Edge) {
        origins[short] = edge
        row.body.facesOn(edge).forEach { keep(it, short) }
    }

    fun consumed(edge: Edge, a: Vertex, b: Vertex) {
        if (edge.curve !is Line || shelf !in row.body.facesOn(edge)) row.missed(shelf)
        spans.getOrPut(edge) { mutableListOf() }.add(a to b)
    }

    // One edge can lose both ends and several spans between them.
    private fun remaining(edge: Edge, cuts: List<Pair<Vertex, Vertex>>) {
        gone += edge
        fun at(v: Vertex) = when (v) {
            edge.startVertex -> edge.start
            edge.endVertex -> edge.end
            else -> edge.passing(v.position, fit.linear) ?: row.missed(shelf)
        }

        val gaps = cuts.map { listOf(it.first, it.second).sortedBy(::at) }.sortedBy { at(it.first()) }
        val points = listOf(edge.startVertex) + gaps.flatten() + edge.endVertex
        points.chunked(2).forEach { (a, b) ->
            if (a !== b) {
                if (at(a) >= at(b) || a.position.distanceTo(b.position) <= fit.linear) row.missed(shelf)
                retain(edge, Edge(edge.curve, at(a), at(b), a, b))
            }
        }
    }

    private fun loops(face: Face, extra: List<Edge>): List<Loop> {
        val (changed, kept) = face.loops.partition { loop -> loop.coedges.any { it.edge in gone } }
        val known = changed.flatMap { it.coedges }.associate { it.edge to it.forward }
        val edges = (known.keys.filterNot { it in gone } + extra).toMutableSet()
        val byEnd = edges.flatMap { listOf(it.startVertex to it, it.endVertex to it) }.groupBy({ it.first }, { it.second })
        val starts = edges.filter { it in startsOnBore || it in rims || (origins[it] ?: it) in known }
        val loops = starts.mapNotNull { first ->
            if (!edges.remove(first)) return@mapNotNull null
            val forward = first in startsOnBore || (first !in rims && known.getValue(origins[first] ?: first))
            val loop = mutableListOf(Coedge(first, forward))
            while (loop.last().endVertex !== loop.first().startVertex) {
                val point = loop.last().endVertex
                val next = byEnd.getValue(point).singleOrNull { it in edges } ?: row.missed(face)
                loop += Coedge(next, next.startVertex === point)
                edges.remove(next)
            }
            Loop(loop)
        }
        if (edges.isNotEmpty() || loops.isEmpty()) row.missed(face)
        return kept + loops
    }

    private fun regions(face: Face, extra: List<Edge>): List<Face> {
        val loops = loops(face, extra)
        if (face !== shelf || loops.size == 1) return listOf(face.withLoops(loops))
        val (outer, holes) = loops.partition { face.withLoops(listOf(it)).parameterArea() > 0 }
        if (outer.isEmpty()) row.missed(face)
        val plates = outer.mapIndexed { i, loop ->
            Face(face.surface, face.forward, listOf(loop), row.name(face, i), face.origins)
        }
        val boxes = BoxTree(plates.map { it.box })
        val nested = holes.groupBy { loop ->
            val p = loop.coedges.first().edge.midpoint
            boxes.overlapping(Aabb(p, p), fit.linear).singleOrNull { plates[it].holds(p, fit) } ?: row.missed(face)
        }
        return plates.mapIndexed { i, plate -> plate.withLoops(plate.loops + nested[i].orEmpty()) }
    }

    fun closed(): Map<Face, List<Face>> {
        spans.forEach { (edge, cuts) -> remaining(edge, cuts) }
        return added.mapValues { (face, extra) -> regions(face, extra) }
    }
}
