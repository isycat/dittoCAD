package dittocad.kernel.construct

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex

/** Runs of [body]'s edges from vertex to vertex, along edges [takes] holds for. */
internal class EdgeWalks(body: Body, private val takes: (Edge) -> Boolean) {
    private val atVertex = body.edges.flatMap { listOf(it.startVertex to it, it.endVertex to it) }.groupBy({ it.first }, { it.second })

    private fun far(edge: Edge, from: Vertex) = if (edge.startVertex === from) edge.endVertex else edge.startVertex

    /** Where [run], walked from [from], ends. */
    fun end(from: Vertex, run: List<Edge>): Vertex = run.fold(from) { at, edge -> far(edge, at) }

    /** Whether one edge of the body, taken or not, joins [from] and [to]. */
    fun joined(from: Vertex, to: Vertex): Boolean = atVertex[from].orEmpty().any { far(it, from) === to }

    /** The run from [from] to another of [ends], through none of them, however long, where there is but one way on all along; null where not. */
    fun only(from: Vertex, ends: Set<Vertex>): List<Edge>? {
        val run = LinkedHashSet<Edge>()
        var at = from
        do {
            val edge = atVertex[at].orEmpty().filter { it !in run && takes(it) }.distinct().singleOrNull() ?: return null
            run += edge
            at = far(edge, at)
        } while (at !in ends)
        return run.toList().takeIf { at !== from }
    }

    /** Each run of at most [most] edges from [from] to another of [ends], through none of them. */
    fun runs(from: Vertex, ends: Set<Vertex>, most: Int): List<List<Edge>> {
        val found = ArrayList<List<Edge>>()
        fun walk(at: Vertex, run: List<Edge>) {
            if (run.size == most) return
            for (edge in atVertex[at].orEmpty().filter { it !in run && takes(it) }) {
                val next = far(edge, at)
                when {
                    next === from -> Unit
                    next in ends -> found += run + edge
                    else -> walk(next, run + edge)
                }
            }
        }
        walk(from, emptyList())
        return found
    }
}
