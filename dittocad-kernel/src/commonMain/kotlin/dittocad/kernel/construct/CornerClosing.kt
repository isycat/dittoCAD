package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops

/**
 * Closes the gap a face leaves with a face that touched it only at a corner: that one runs on over the whole gap, and
 * every edge that ended round it is taken on, or back, to where it comes to that face.
 */
internal class CornerClosing(private val body: Body, private val gone: Face, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)
    private val runs = EdgeRuns(body, tolerance)
    private val rim = gone.loops.singleOrNull()?.coedges.orEmpty()

    /** [body] without the face, closed over from each corner in turn, where that closes it. */
    fun closed(): Sequence<Body> = rim.indices.asSequence().mapNotNull { at -> outcomeOf { over(rim.drop(at) + rim.take(at)) }.orNull() }

    private fun over(from: List<Coedge>): Body {
        val beside = from.map { use -> body.facesOn(use.edge).singleOrNull { it !== gone } ?: unmet() }
        val corner = from.first().startVertex
        val fan = fan(corner, beside.last(), beside.first())
        val cover = fan.faces.singleOrNull() ?: unmet()
        val round = from.drop(1).mapIndexed { i, use -> fan(use.startVertex, beside[i], beside[i + 1]) }
        val spokes = round.flatMap { it.edges }
        val faces = round.flatMapIndexed { i, one -> one.faces + beside[i + 1] }.dropLast(1)
        val stops = spokes.map { (edge, at) -> Vertex(runs.nearest(edge.curve, cover.surface, at.position) ?: unmet()) }
        val ran = LinkedHashMap<Edge, Edge>()
        fun run(edge: Edge, at: Vertex, to: Vertex) {
            ran[edge] = runs.ended(ran[edge] ?: edge, at, to) ?: unmet()
        }
        run(fan.edges.last().first, corner, stops.first())
        run(fan.edges.first().first, corner, stops.last())
        spokes.forEachIndexed { i, (edge, at) -> run(edge, at, stops[i]) }
        val added = LinkedHashMap<Face, MutableList<Edge>>()
        faces.forEachIndexed { i, face ->
            val curve = borders.crossing(cover.surface, face.surface, stops[i], stops[i + 1]) ?: unmet()
            val edge = borders.between(curve, stops[i], stops[i + 1])?.edge ?: unmet()
            listOf(cover, face).forEach { added.getOrPut(it) { ArrayList() } += edge }
        }
        return rebuilt(ran, added)
    }

    private fun rebuilt(ran: Map<Edge, Edge>, added: Map<Face, List<Edge>>): Body {
        val dropped = rim.mapTo(LinkedHashSet()) { it.edge }
        return Body(
            body.faces.filter { it !== gone }.map { face ->
                val spare = added[face].orEmpty().toMutableList()
                if (face.edges.none { it in ran || it in dropped }) return@map face
                face.withLoops(
                    face.loops.map { loop ->
                        if (loop.coedges.none { it.edge in ran || it.edge in dropped }) return@map loop
                        val uses = loop.coedges.filter { it.edge !in dropped }.map { Coedge(ran[it.edge] ?: it.edge, it.forward) }
                        runs.joined(uses, spare) ?: unmet()
                    },
                )
            },
            null,
        )
    }

    private class Fan(val edges: List<Pair<Edge, Vertex>>, val faces: List<Face>)

    /** The edges at [at] off the rim, in their order from the face [from] round to the face [to], and the faces between them. */
    private fun fan(at: Vertex, from: Face, to: Face): Fan {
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
}
