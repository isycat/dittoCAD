package dittocad.kernel.blend

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

// Consecutive crossings on the tangent line bound intervals inside one simple polygon.
internal class RibSections(private val picked: Edge, private val into: Vec3, private val depth: Double, private val tolerance: Tolerance) {
    private val origin = picked.startVertex.position
    private val axis = (picked.endVertex.position - origin).normalized()

    internal class Section(val across: List<Coedge>, val past: List<Coedge>, val a: Vertex, val b: Vertex)

    private fun x(at: Vertex) = (at.position - origin) dot into

    private fun usable(use: Coedge): Boolean {
        val away = use.edge.curve is Line || use.edge.bounds.reachAlong(origin, -into) < -depth - tolerance.linear
        return away && abs(x(use.startVertex) - depth) > tolerance.linear
    }

    private fun hit(use: Coedge): Vertex {
        val (p, q) = use.startVertex to use.endVertex
        val t = (depth - x(p)) / (x(q) - x(p))
        return Vertex(p.position + (q.position - p.position) * t)
    }

    private class Crossing(val index: Int, val vertex: Vertex, val enters: Boolean)

    private fun crossings(rim: List<Coedge>): List<Crossing> = rim.mapIndexedNotNull { i, use ->
        val starts = x(use.startVertex) < depth
        val ends = x(use.endVertex) < depth
        if (starts == ends) null else Crossing(i, hit(use), ends)
    }

    private fun pair(hits: List<Crossing>): Map<Int, Int>? {
        val byPosition = hits.sortedBy { (it.vertex.position - origin) dot axis }
        return byPosition.chunked(2).associate { pair ->
            val (a, b) = pair
            if (a.enters == b.enters || a.vertex.position.distanceTo(b.vertex.position) <= tolerance.linear) return null
            if (a.enters) b.index to a.index else a.index to b.index
        }
    }

    private fun connected(rim: List<Coedge>, hits: List<Crossing>, next: Map<Int, Int>): List<Section>? {
        fun between(start: Int, stop: Int): List<Coedge> = if (start <= stop) {
            rim.subList(start, stop)
        } else {
            rim.subList(start, rim.size) + rim.subList(0, stop)
        }
        val first = hits.indexOfFirst(Crossing::enters)
        val paths = (hits.drop(first) + hits.take(first)).chunked(2).associate { (a, b) -> a.index to (a to b) }
        val pick = rim.indexOfFirst { it.edge === picked }
        val seed = paths.keys.lastOrNull { it <= pick } ?: paths.keys.last()
        fun after(i: Int) = next.getValue(paths.getValue(i).second.index)
        val ordered = generateSequence(seed) { after(it).takeUnless { i -> i == seed } }
        val sections = ordered.map { i ->
            val (a, b) = paths.getValue(i)
            val across = between(a.index, b.index + 1)
            val past = between(b.index + 1, after(i))
            Section(across, past, a.vertex, b.vertex)
        }.toList()
        return sections.takeIf { chain ->
            chain.first().across.any { it.edge === picked } &&
                chain.all { section -> section.across.all { x(it.startVertex) >= -tolerance.linear } }
        }
    }

    fun sections(top: Face): List<Section>? {
        val rim = top.loops.singleOrNull()?.coedges?.takeIf { it.all(::usable) } ?: return null
        val hits = crossings(rim)
        val next = pair(hits)?.takeIf { it.isNotEmpty() } ?: return null
        return connected(rim, hits, next)
    }
}
