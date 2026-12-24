package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over

/**
 * Closes the gap a face leaves with a face that touched it only at a corner: that one runs on over the whole gap, and
 * every edge that ended round it is taken on, or back, to where it comes to that face.
 */
internal class CornerClosing(body: Body, gone: Face, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)
    private val runs = EdgeRuns(body, tolerance)
    private val gap = GapRim(body, gone, tolerance)

    /** [body] without the face, closed over from each corner in turn, where that closes it. */
    fun closed(): Sequence<Body> = gap.turns.mapNotNull { from -> outcomeOf { over(from) }.orNull() }

    private fun over(from: List<Coedge>): Body {
        val beside = from.map(gap::beyond)
        val corner = from.first().startVertex
        val fan = gap.fan(corner, beside.last(), beside.first())
        val cover = fan.faces.singleOrNull() ?: unmet()
        val round = from.drop(1).mapIndexed { i, use -> gap.fan(use.startVertex, beside[i], beside[i + 1]) }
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
        return gap.rebuilt(ran, added)
    }
}
