package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * Closes the gap a face leaves with the face beyond one of its edges: that one runs on over the whole gap, as the next
 * fillet of a chain over the place of a piece between it and the one after, and every edge that ended round the gap is
 * taken on, or back, to where it comes to that face.
 */
internal class CarriedOver(private val body: Body, private val gone: Face, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)
    private val runs = EdgeRuns(body, tolerance)
    private val gap = GapRim(body, gone, tolerance)

    /** [body] without the face, closed over from each edge of it in turn, where that closes it. */
    fun closed(): Sequence<Body> = gap.turns.mapNotNull { from -> outcomeOf { Over(from).closed() }.orNull() }

    /** The gap closed by the face beyond the first of [from], the edges of its rim in their order. */
    private inner class Over(private val from: List<Coedge>) {
        private val shared = from.first()
        private val cover = gap.beyond(shared)
        private val laid: Surface =
            (cover.surface as? BSplineSurface)?.runOnPastBorders(gone.bounds.size.length, tolerance) ?: cover.surface
        private val beside = from.drop(1).map(gap::beyond).ifEmpty { unmet() }

        /** The corners of the rim from the end of the shared edge round to its start, each with what ends there. */
        private val round = listOf(gap.fan(shared.endVertex, cover, beside.first())) +
            beside.zipWithNext().mapIndexed { i, (one, next) -> gap.fan(from[i + 2].startVertex, one, next) } +
            gap.fan(shared.startVertex, beside.last(), cover)

        /** The edges that end round the gap, but the two the cover itself ends on. */
        private val spokes = round.flatMap { it.edges }.drop(1).dropLast(1)

        /** The faces round the gap, each between two of the spokes, the first and the last between one and the cover's own edge. */
        private val faces = round.flatMapIndexed { i, one -> one.faces + listOfNotNull(beside.getOrNull(i)) }

        private val ran = LinkedHashMap<Edge, Edge>()
        private val added = LinkedHashMap<Face, MutableList<Edge>>()

        fun closed(): Body {
            // Where the cover has no edge of its own at a corner of the gap, nothing says how it runs on past there.
            if (spokes.isEmpty() || round.first().edges.isEmpty() || round.last().edges.isEmpty()) unmet()
            val ends = listOf(round.first().edges.first() to spokes.first(), round.last().edges.last() to spokes.last())
            val rails = ends.map { (rail, spoke) -> railTo(rail, spoke) }
            val stops = ArrayList<Vertex>()
            spokes.forEachIndexed { i, (edge, at) ->
                val stop = rails[0]?.takeIf { i == 0 } ?: rails[1]?.takeIf { i == spokes.lastIndex } ?: stop(edge, at)
                // Edges that come to the cover in one point end there together.
                stops += stops.lastOrNull()?.takeIf { it.position.distanceTo(stop.position) <= tolerance.linear } ?: stop
            }
            spokes.forEachIndexed { i, (edge, at) ->
                if (stops[i] !== at) ran[edge] = runs.ended(ran[edge] ?: edge, at, stops[i]) ?: unmet()
            }
            // Where the cover's own edge ran on to the first stop, the face along it is closed there already.
            val corners = listOf(shared.endVertex.takeIf { rails[0] == null }) + stops + shared.startVertex.takeIf { rails[1] == null }
            faces.forEachIndexed { i, face ->
                val (one, next) = (corners[i] ?: return@forEachIndexed) to (corners[i + 1] ?: return@forEachIndexed)
                if (one !== next) add(face, seam(face, one, next))
            }
            return gap.rebuilt(ran, added, cover to laid)
        }

        private fun add(face: Face, edge: Edge) = listOf(cover, face).forEach { added.getOrPut(it) { ArrayList() } += edge }

        /** Where [edge], which ended at [at], comes to the cover: at [at] itself where that lies there as nearly as a file fits its edges. */
        private fun stop(edge: Edge, at: Vertex): Vertex {
            val met = runs.nearest(edge.curve, laid, at.position) ?: unmet()
            val own = at === shared.startVertex || at === shared.endVertex
            return if (own && met.distanceTo(at.position) <= LOOSEST_FIT) at else Vertex(met)
        }

        /**
         * Where the cover runs smoothly along the face between its own edge [rail] and [spoke], the next straight edge
         * there: that edge only touches the cover, so no crossing is found, and it ends where the line the two run
         * smoothly along, straight on as the cover runs on, crosses it. That line is added to both.
         */
        private fun railTo(rail: Pair<Edge, Vertex>, spoke: Pair<Edge, Vertex>): Vertex? {
            val (edge, at) = rail
            val along = body.facesOn(edge).singleOrNull { it !== cover && it in body.facesOn(spoke.first) }
                ?.takeIf { smoothAlong(edge, cover, it, tolerance) }
            val line = leaving(edge, at)
            val met = (spoke.first.curve as? Line)?.let { wall -> line?.let { crossing(wall, it, tolerance) } }
            if (along == null || line == null || met == null) return null
            val far = (met - at.position) dot line.direction
            val off = maxOf(met.distanceTo(at.position + line.direction * far), abs(laid.signedDistance(met)))
            return when {
                far < -tolerance.linear || off > LOOSEST_FIT -> null
                // The two cross where the cover's own edge ends already.
                far <= tolerance.linear -> at
                else -> Vertex(met).also { to ->
                    val run = met - at.position
                    add(along, Edge(Line(at.position, run.normalized()), 0.0, run.length, at, to))
                }
            }
        }

        /** The line on which [edge] leaves its end [at]; null where it has no direction there. */
        private fun leaving(edge: Edge, at: Vertex): Line? {
            val way = if (edge.startVertex === at) edge.curve.derivative(edge.start) * -1.0 else edge.curve.derivative(edge.end)
            return if (way.length == 0.0) null else Line(at.position, way.normalized())
        }

        /** The edge the cover meets [face] in from [one] to [next]. */
        private fun seam(face: Face, one: Vertex, next: Vertex): Edge {
            val curve = borders.crossing(laid, face.surface, one, next) ?: unmet()
            return borders.between(curve, one, next)?.edge?.let(::pinned) ?: unmet()
        }
    }

    /**
     * [edge] ending exactly at its corners. Two faces that all but touch near a corner part from the curve they meet in
     * there by less than a file fits its edges, and the edge goes straight on to the corner between them.
     */
    private fun pinned(edge: Edge): Edge {
        val (start, end) = edge.startVertex.position to edge.endVertex.position
        val off = { t: Double, at: Vec3 -> edge.curve.point(t).distanceTo(at) }
        if (maxOf(off(edge.start, start), off(edge.end, end)) <= tolerance.linear) return edge
        val spline = edge.curve.asSpline(edge.start, edge.end, tolerance.linear)
        val points = listOf(start) + spline.points.drop(1).dropLast(1) + end
        val put = BSplineCurve(spline.degree, spline.knots, points, spline.weights)
        return Edge(put, put.from, put.to, edge.startVertex, edge.endVertex)
    }
}
