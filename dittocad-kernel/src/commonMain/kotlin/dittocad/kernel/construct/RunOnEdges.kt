package dittocad.kernel.construct

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/**
 * [body] with each of [runs], an edge between a face that stays and one that moves whose corners the move takes past
 * each other, run on the other way instead of given up: a chassis plate's bottom pushed
 * out past where its narrow front tab kicks up a few degrees keeps the tab's sides, which run back under the wide plate
 * as the walls of a notch whose roof is the kick-up's underside carried on. The face that stays then has the edges
 * either side of it crossing, where the faces at the edge's two ends meet it: both edges part there, and what of the
 * face's loop lies between the crossing and the edge becomes a face of its own, on the same surface facing the other
 * way, the notch's wall. Each edge keeps its faces; the only faces that meet anew are the two at the edge's ends, at the
 * crossing. Where the faces' loops would cross otherwise the run is not made, and the edge is given up ([EdgeFlips]).
 */
internal class RunOnEdges(private val body: Body, private val runs: List<Run>) {
    /**
     * [edge], whose corners passed each other, between [stays] and the face that moves; on [stays], the edges [before]
     * and [after] it in its loop, which cross at [crossing] once moved, each running from [ends] where it meets them.
     */
    class Run(val edge: Edge, val stays: Face, val before: Coedge, val after: Coedge, val crossing: Vertex, val ends: Map<Vertex, Vec3>)

    /** Each edge made, by the edge it replaces: the run edge, and the two parts of each edge either side of it. */
    private val parts = LinkedHashMap<Edge, List<Edge>>()

    /** The faces made: the face of each run's loop past its crossing. */
    private val walls = LinkedHashMap<Face, Face>()

    /** The edges made on no curve of their own: none, each lies on its old curve. */
    val made: Set<Edge> get() = emptySet()

    fun result(): Body? {
        runs.forEach { run -> if (!plan(run)) return null }
        val runByStays = runs.associateBy { it.stays }
        val affected = LinkedHashSet<Face>()
        parts.keys.forEach { affected += body.facesOn(it) }
        affected += runByStays.keys
        if (affected.isEmpty()) return body
        val replacements = affected.associateWith { face ->
            val run = runByStays[face]
            if (run == null) listOf(face.withLoops(face.loops.map(::rebuilt))) else stayed(face, run)
        }
        return carriedBody(body, replacements, emptyList())
    }

    /** Whether [run] can be made: its two edges part at its crossing, and the run edge is turned round. */
    private fun plan(run: Run): Boolean {
        val (start, end) = run.edge.startVertex to run.edge.endVertex
        val turned = Edge(run.edge.curve, at(run, end), at(run, start), end, start).takeIf { it.start < it.end }
        val before = split(run.before.edge, run)
        val after = split(run.after.edge, run)
        if (turned == null || before == null || after == null) return false
        parts[run.edge] = listOf(turned)
        parts[run.before.edge] = before
        parts[run.after.edge] = after
        return true
    }

    // Where along [run]'s edge [vertex] stands once moved.
    private fun at(run: Run, vertex: Vertex): Double = run.edge.curve.parameter(run.ends.getValue(vertex))

    /** [edge] parted at [run]'s crossing, in its own order; null where the crossing does not lie between its moved ends. */
    private fun split(edge: Edge, run: Run): List<Edge>? {
        val (a, b) = edge.startVertex to edge.endVertex
        val curve = edge.curve
        val (ta, tb) = curve.parameter(run.ends[a] ?: a.position) to curve.parameter(run.ends[b] ?: b.position)
        val tc = curve.parameter(run.crossing.position)
        if (!(ta < tc && tc < tb)) return null
        return listOf(Edge(curve, ta, tc, a, run.crossing), Edge(curve, tc, tb, run.crossing, b))
    }

    /** [coedge] with its edge made anew: one coedge, or two where the edge parts, in the order it runs. */
    private fun rebuiltOf(coedge: Coedge): List<Coedge> {
        val made = parts[coedge.edge] ?: return listOf(coedge)
        if (made.size == 1) {
            val edge = made.single()
            return listOf(Coedge(edge, edge.startVertex === coedge.startVertex))
        }
        return if (coedge.forward) made.map { Coedge(it, true) } else made.reversed().map { Coedge(it, false) }
    }

    private fun rebuilt(loop: Loop): Loop = Loop(loop.coedges.flatMap(::rebuiltOf))

    /**
     * [face], the face [run] stays on: its loop with the run's edge and the edges' parts toward it taken out as a face of
     * its own facing the other way, the rest kept.
     */
    private fun stayed(face: Face, run: Run): List<Face> {
        val loops = face.loops.map(::rebuilt)
        val holding = loops.single { loop -> loop.coedges.any { it.edge === parts.getValue(run.edge).single() } }
        val coedges = holding.coedges
        val from = coedges.indexOfFirst { it.endVertex === run.crossing }
        val to = coedges.indexOfLast { it.startVertex === run.crossing }
        val (wall, kept) = if (from < to) {
            coedges.subList(from + 1, to) to coedges.take(from + 1) + coedges.drop(to)
        } else {
            (coedges.drop(from + 1) + coedges.take(to)) to coedges.subList(to, from + 1)
        }
        val inside = wall.any { it.edge === parts.getValue(run.edge).single() }
        val (turned, rest) = if (inside) wall to kept else kept to wall
        val name = FaceName("${face.name.value}#${walls.size + 1}")
        val made = Face(face.surface, !face.forward, listOf(Loop(turned)), name, face.origins + name)
        walls[face] = made
        return listOf(face.withLoops(loops.map { if (it === holding) Loop(rest) else it }), made)
    }

    /**
     * The runs of [edges], each turned by the move: where one stays on a face that stays, between a corner of three faces
     * at either end, and the edges either side of it on that face cross between their moved ends where the faces at its
     * ends meet it ([settle] steps there from a point near). All of them, or none.
     */
    class Finder(
        private val body: Body,
        private val stays: (Face) -> Boolean,
        private val moved: (Vertex) -> Vec3,
        private val surfaceOf: (Face) -> Surface,
        private val settle: (List<Surface>, Vec3) -> Vec3,
        private val tolerance: Tolerance,
    ) {
        private val facesOf = body.facesOf

        fun runs(edges: List<Edge>): List<Run> {
            val found = edges.map { runOf(it) ?: return emptyList() }
            return found.takeIf { runs -> runs.map { it.stays }.distinct().size == runs.size }.orEmpty()
        }

        private fun runOf(edge: Edge): Run? {
            val kept = facesOf.getValue(edge).singleOrNull(stays) ?: return null
            val loop = kept.loops.single { loop -> loop.coedges.any { it.edge === edge } }.coedges
            val index = loop.indexOfFirst { it.edge === edge }
            val (before, after) = loop[(index - 1).mod(loop.size)] to loop[(index + 1) % loop.size]
            val sides = listOf(before, after).mapNotNull { side -> facesOf.getValue(side.edge).singleOrNull { it !== kept } }.distinct()
            val near = (moved(edge.startVertex) + moved(edge.endVertex)) / 2.0
            val on = (sides + kept).map(surfaceOf)
            val at = tried {
                settle(on, near)
            }?.takeIf { at -> sides.size == 2 && on.all { abs(it.signedDistance(at)) <= tolerance.linear } }
            val all = listOf(edge, before.edge, after.edge).flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            return at?.let { Run(edge, kept, before, after, Vertex(it), all.associateWith(moved)) }
                ?.takeIf { run -> listOf(before.edge, after.edge).all { side -> between(side, run) } }
        }

        // Whether [run]'s crossing lies on [side] strictly between its moved ends.
        private fun between(side: Edge, run: Run): Boolean {
            val (a, b) = run.ends.getValue(side.startVertex) to run.ends.getValue(side.endVertex)
            val chord = b - a
            val along = (run.crossing.position - a) dot chord
            val off = side.curve.point(side.curve.parameter(run.crossing.position)).distanceTo(run.crossing.position)
            return off <= tolerance.linear && along > tolerance.linear * chord.length &&
                along < chord.dot(chord) - tolerance.linear * chord.length
        }
    }
}
