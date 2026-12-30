package dittocad.kernel.construct

import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

/** The rim [gone] leaves in [body] when it is taken off, and the body closed anew round it. */
internal class GapRim(private val body: Body, private val gone: Face, tolerance: Tolerance) {
    private val runs = EdgeRuns(body, tolerance)
    private val rim = gone.loops.singleOrNull()?.coedges.orEmpty()

    /** The rim begun at each of its edges in turn. */
    val turns: Sequence<List<Coedge>> = rim.indices.asSequence().map { at -> rim.drop(at) + rim.take(at) }

    /** The face across [use] of the rim. */
    fun beyond(use: Coedge): Face = body.facesOn(use.edge).singleOrNull { it !== gone } ?: unmet()

    /** Edges off the rim, each with its end on it, in their order from one face at a corner round to another, and the [faces] between them. */
    class Fan(val edges: List<Pair<Edge, Vertex>>, val faces: List<Face>)

    /** The edges at [at] off the rim, in their order from the face [from] round to the face [to], and the faces between them. */
    fun fan(at: Vertex, from: Face, to: Face): Fan {
        val edges = ArrayList<Pair<Edge, Vertex>>()
        val faces = ArrayList<Face>()
        var on = from
        val left = body.edgesEnding(at).filterTo(ArrayList()) { it !in gone.edges }
        while (on !== to) {
            val edge = left.singleOrNull { on in body.facesOn(it) } ?: unmet()
            left -= edge
            edges += edge to at
            on = body.facesOn(edge).singleOrNull { it !== on } ?: unmet()
            if (on !== to) faces += on
        }
        return Fan(edges, faces)
    }

    /** The body without the face, its edges as [ran] and those [added] to each face closing the gap; each of [laid] on its new surface. */
    fun rebuilt(ran: Map<Edge, Edge>, added: Map<Face, List<Edge>>, laid: Map<Face, Surface> = emptyMap()): Body {
        val dropped = rim.mapTo(LinkedHashSet()) { it.edge }
        val touched = (ran.keys + dropped).flatMap(body::facesOn).distinct().filter { it !== gone }
        val replaced = LinkedHashMap<Face, List<Face>>(touched.size + 1).apply { put(gone, emptyList()) }
        touched.forEach { face ->
            val spare = added[face].orEmpty().toMutableList()
            val loops = face.loops.map { loop ->
                if (loop.coedges.none { it.edge in ran || it.edge in dropped }) return@map loop
                val uses = loop.coedges.filter { it.edge !in dropped }.map { Coedge(ran[it.edge] ?: it.edge, it.forward) }
                runs.joined(uses, spare) ?: unmet()
            }
            val remade = laid[face]?.let { Face(it, face.forward, loops, face.name, face.origins) } ?: face.withLoops(loops)
            replaced[face] = listOf(remade)
        }
        return carriedBody(body, replaced, emptyList())
    }
}
