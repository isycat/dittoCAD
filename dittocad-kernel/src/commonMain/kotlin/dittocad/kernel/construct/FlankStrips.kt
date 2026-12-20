package dittocad.kernel.construct

import dittocad.kernel.geometry.Line
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

internal class FlankStrip(val lost: List<Face>, val outer: Edge, val inner: Edge) {
    val rail = Coedge(outer, ((outer.curve as Line).direction dot (inner.curve as Line).direction) > 0.0)
}

// Each disappearing strip leaves its outer rail between the shaft and the flute.
internal class FlankStrips(private val body: Body, strips: List<FlankStrip>, private val incident: (Edge) -> List<Face> = body::facesOn) {
    private val lost = strips.flatMap { it.lost }.toSet()
    private val rails = strips.associate { it.inner to it.rail }
    private val points = rails.flatMap { (edge, rail) ->
        listOf(edge.startVertex to rail.startVertex, edge.endVertex to rail.endVertex)
    }.toMap()
    private val removed = lost.flatMap { it.edges }.toSet() - strips.map { it.outer }.toSet()
    private val separate = rails.size == strips.size && points.size == 2 * rails.size && points.values.none { it in points }
    private val placed by lazy {
        points.keys.flatMap(body::edgesEnding).distinct().filterNot { it in removed }.associateWith { edge ->
            val start = points[edge.startVertex] ?: edge.startVertex
            val end = points[edge.endVertex] ?: edge.endVertex
            Edge(edge.curve, edge.start, edge.end, start, end)
        }
    }

    fun closed(): Body? {
        if (!separate) return null
        val beside = (removed + placed.keys).flatMap(incident).toSet() - lost
        val altered = beside.associateWith { face ->
            val loops = face.loops.map { loop ->
                val path = loop.coedges.mapNotNull(::joined)
                if (path.isEmpty() || path.indices.any { path[it].endVertex !== path[(it + 1) % path.size].startVertex }) return null
                Loop(path)
            }
            listOf(face.withLoops(loops))
        }
        return carriedBody(body, altered + lost.associateWith { emptyList<Face>() }, emptyList(), passing = true)
    }

    private fun joined(use: Coedge): Coedge? {
        val rail = rails[use.edge]
        return when {
            rail != null -> if (use.forward) rail else rail.reversed()
            use.edge in removed -> null
            else -> placed[use.edge]?.let { Coedge(it, use.forward) } ?: use
        }
    }
}
