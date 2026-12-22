package dittocad.kernel.construct

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

/**
 * [body] with each edge of [gone] taken out and its two corners made one: a move that brings an edge's corners together,
 * neither passing the other, closes it to a point, and the faces at its two ends meet there with its own two, as they met
 * before a move the other way split that corner in two ([CornerSplits]): a nut's top moved down and back up, each flat's
 * short edge along the top closing to the point the top's circle touched the flat at. The corner stands where the edge's
 * middle was, and a [Resurfacing] then places it on the moved surfaces. No two of [gone] share a corner.
 */
internal class EdgeCollapses(private val body: Body, private val gone: List<Edge>) {
    private val merged = LinkedHashMap<Vertex, Vertex>().also { corners ->
        gone.forEach { edge ->
            val corner = Vertex((edge.startVertex.position + edge.endVertex.position) / 2.0)
            corners[edge.startVertex] = corner
            corners[edge.endVertex] = corner
        }
    }

    /** The corners the edges closed to. */
    val corners: Set<Vertex> get() = merged.values.toSet()

    fun result(): Body {
        val corners = merged
        val out = gone.toSet()
        val made = LinkedHashMap<Edge, Edge>()
        val rebuilt = { edge: Edge ->
            made.getOrPut(edge) {
                val (start, end) = (corners[edge.startVertex] ?: edge.startVertex) to (corners[edge.endVertex] ?: edge.endVertex)
                if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
            }
        }
        val incident = corners.keys.flatMapTo(LinkedHashSet()) { body.facesAt.getValue(it) }
        val replacements = incident.associateWith { face ->
            val loops = face.loops.map { loop ->
                if (loop.coedges.none { it.startVertex in corners || it.endVertex in corners }) {
                    loop
                } else {
                    Loop(loop.coedges.filterNot { it.edge in out }.map { Coedge(rebuilt(it.edge), it.forward) })
                }
            }
            listOf(face.withLoops(loops))
        }
        return carriedBody(body, replacements, emptyList())
    }
}
