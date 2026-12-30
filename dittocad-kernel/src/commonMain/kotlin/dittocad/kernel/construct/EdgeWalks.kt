package dittocad.kernel.construct

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.concurrent.Volatile

/** Counted work inside [EdgeWalks]: vertices whose incident edges were read from `body.facesAt`. */
internal object EdgeWalkWork {
    @Volatile
    var verticesRead: Long = 0L
}

/** Runs of [body]'s edges from vertex to vertex, along edges [takes] holds for. */
internal class EdgeWalks(body: Body, private val takes: (Edge) -> Boolean) {
    private val facesAt: Map<Vertex, List<Face>> = body.facesAt
    private val atVertex = LinkedHashMap<Vertex, List<Edge>>()

    private fun edgesAt(vertex: Vertex): List<Edge> = atVertex.getOrPut(vertex) {
        EdgeWalkWork.verticesRead++
        val faces = facesAt[vertex] ?: return@getOrPut emptyList()
        val found = LinkedHashSet<Edge>()
        for (face in faces) {
            for (edge in face.edges) {
                if (edge.startVertex === vertex || edge.endVertex === vertex) found += edge
            }
        }
        found.toList()
    }

    private fun far(edge: Edge, from: Vertex) = if (edge.startVertex === from) edge.endVertex else edge.startVertex

    /** Where [run], walked from [from], ends. */
    fun end(from: Vertex, run: List<Edge>): Vertex = run.fold(from) { at, edge -> far(edge, at) }

    /** Whether one edge of the body, taken or not, joins [from] and [to]. */
    fun joined(from: Vertex, to: Vertex): Boolean = edgesAt(from).any { far(it, from) === to }

    /** The run from [from] to another of [ends], through none of them, however long, where there is but one way on all along; null where not. */
    fun only(from: Vertex, ends: Set<Vertex>): List<Edge>? {
        val run = LinkedHashSet<Edge>()
        var at = from
        do {
            val edge = edgesAt(at).filter { it !in run && takes(it) }.singleOrNull() ?: return null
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
            for (edge in edgesAt(at)) {
                if (edge in run || !takes(edge)) continue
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
