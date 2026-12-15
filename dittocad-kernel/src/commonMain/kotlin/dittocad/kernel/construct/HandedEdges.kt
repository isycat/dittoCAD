package dittocad.kernel.construct

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.contactWith
import dittocad.kernel.topology.withLoops

/**
 * [body] with each of [chains] handed over: a run of edges between faces that move and a face that stays, [Chain.kept],
 * that lies along a third face's surface too, [Chain.onto], which stays and holds the corners at the run's two ends. A
 * boss standing on a block's side, its underside on the line where a chamfer along the block's edge runs into the side,
 * meets the chamfer along that line, and the side's plane passes along it as well; a drive dog's pin meets the round
 * under it where the round runs into the disk's rim. Moved off that line, the moving faces leave the edges to the two
 * that stay, which go on meeting there, and meet the third face instead, which fills in between: the chamfer run on
 * past the side would stand out of it.
 *
 * Each edge of the run becomes one between [Chain.kept] and [Chain.onto], on its curve, between its corners where they
 * stand; each moving face gets a new edge with [Chain.onto] beside it, from corners of its own. Where a moving face
 * already meets [Chain.onto] at an end of the run, as a pin's wall meets the rim above the round, that edge runs on to
 * the next new corner and no new edge is made there. The new corners stand where the old ones did, and the new edges on
 * the old ones' curves ([made]): a [Resurfacing] then places them where the moved faces meet [Chain.onto]. The face
 * [Chain.onto]'s loop through the run's two ends parts in two there: one runs round by [Chain.kept]'s side and closes
 * along the run, the other runs round by the moving faces' side and closes along the new edges.
 */
internal class HandedEdges(private val body: Body, private val chains: List<Chain>, private val stays: (Face) -> Boolean) {
    /**
     * A run of [edges] from one corner of [onto] to another, [corners] in order from the first to the last, each edge
     * between a face that moves and [kept], and lying along [onto] too.
     */
    class Chain(val edges: List<Edge>, val corners: List<Vertex>, val kept: Face, val onto: Face)

    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    /** The new end of an edge at one of its old ends: keyed by the edge and the vertex it ended at. */
    private val endsAt = LinkedHashMap<Pair<Edge, Vertex>, Vertex>()

    /** The new edge beside each edge of a run, where one is made. */
    private val beside = LinkedHashMap<Edge, Edge>()

    /** The edges rebuilt with a new end, by the edge each was. */
    private val rebuilt = LinkedHashMap<Edge, Edge>()

    /** The edges made: the new ones beside each run, and those between a moving face and a run's third face that end at a new corner. */
    val made: Set<Edge>
        get() = beside.values.toSet() + rebuilt.filter { (edge, now) ->
            val faces = facesOf.getValue(edge)
            now !== edge && !faces.all(stays) && chains.any { it.onto in faces }
        }.values

    /** The body with every run handed over; null where a run does not part its third face's loop as it should. */
    fun result(): Body? {
        chains.forEach(::plan)
        val faces = body.faces.map { face ->
            val runs = chains.filter { it.onto === face }
            val loops = face.loops.flatMap { loop ->
                val run = runs.firstOrNull { run -> run.corners.first() in loop.vertices() && run.corners.last() in loop.vertices() }
                if (run == null) listOf(Loop(loop.coedges.mapNotNull { coedge(face, it) })) else parted(loop, run) ?: return null
            }
            face.withLoops(loops)
        }
        return Body(faces)
    }

    /** Where the run's new corners and edges go, and which edges end at them. */
    private fun plan(chain: Chain) {
        val (edges, corners) = chain.edges to chain.corners
        val last = edges.size
        val fans = listOf(0 to edges.first(), last to edges.last()).associate { (i, edge) -> i to fan(corners[i], edge, chain.onto) }
        // An end where a moving face already meets the third face folds: that edge runs on to the next new corner.
        val fresh = corners.indices.map { i -> if (fans[i]?.size == 1) null else Vertex(corners[i].position) }
        fans.forEach { (i, fan) ->
            val to = fresh[i] ?: fresh[if (i == 0) 1 else last - 1]!!
            fan.forEach { edge -> endsAt[edge to corners[i]] = to }
        }
        for (i in 1 until last) {
            body.edgesAtEnds.getValue(corners[i]).filter { it !in edges }.forEach { edge -> endsAt[edge to corners[i]] = fresh[i]!! }
        }
        edges.forEachIndexed { i, edge ->
            val ends = listOf(corners[i] to fresh[i], corners[i + 1] to fresh[i + 1]).toMap()
            val (start, end) = ends[edge.startVertex] to ends[edge.endVertex]
            if (start != null && end != null) beside[edge] = Edge(edge.curve, edge.start, edge.end, start, end)
        }
    }

    /**
     * The edges round [corner] on the moving face's side of [edge], from the moving face's other edge there round to
     * the first that [onto] holds.
     */
    private fun fan(corner: Vertex, edge: Edge, onto: Face): List<Edge> {
        val first = facesOf.getValue(edge).first { !stays(it) } to edge
        // Each step takes the face's other edge at the corner and the face across it, until an edge the third face holds.
        val steps = generateSequence(first) { (face, from) ->
            val next = face.edges.firstOrNull { it !== from && (it.startVertex === corner || it.endVertex === corner) }
            next?.takeIf { from === edge || onto !in facesOf.getValue(from) }
                ?.let { e -> (facesOf.getValue(e).firstOrNull { it !== face } ?: face) to e }
        }
        return steps.drop(1).take(body.faces.size).map { it.second }.toList()
    }

    /** [coedge] of [face] with its edge given its new ends, or on the new edge beside it where [face] leaves the run; none where that folds. */
    private fun coedge(face: Face, coedge: Coedge): Coedge? {
        val edge = coedge.edge
        val run = chains.firstOrNull { edge in it.edges }
        if (run != null && face !== run.kept && face !== run.onto) return beside[edge]?.let { Coedge(it, coedge.forward) }
        return Coedge(renewed(edge), coedge.forward)
    }

    private fun renewed(edge: Edge): Edge = rebuilt.getOrPut(edge) {
        val start = endsAt[edge to edge.startVertex] ?: edge.startVertex
        val end = endsAt[edge to edge.endVertex] ?: edge.endVertex
        if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
    }

    /**
     * [loop] of the run's third face parted at the run's two ends: the side round by the kept face closed along the run,
     * the side round by the moving faces closed along the new edges. Null where the run's edges would not run against
     * the kept face's, as two faces sharing an edge do.
     */
    private fun parted(loop: Loop, run: Chain): List<Loop>? {
        val coedges = loop.coedges
        val (first, last) = run.corners.first() to run.corners.last()
        val from = coedges.indexOfFirst { it.startVertex === first }
        val to = coedges.indexOfFirst { it.startVertex === last }
        if (from < 0 || to < 0) return null
        val ahead = (coedges.drop(from) + coedges.take(from)).take((to - from).mod(coedges.size))
        val back = (coedges.drop(to) + coedges.take(to)).take((from - to).mod(coedges.size))
        // The side that leaves the first corner by an edge of the moving faces' fan is theirs.
        val fan = fan(first, run.edges.first(), run.onto)
        val (moving, keptSide) = if (ahead.first().edge in fan) ahead to back else back to ahead
        val forwardRun = keptSide === back
        val along = runCoedges(run, forwardRun)
        val keptOn = run.kept.loops.flatMap { it.coedges }.associateBy { it.edge }
        if (along.any { c -> keptOn[c.edge]?.forward == c.forward }) return null
        val news = run.edges.mapNotNull { beside[it] }
        val close = (if (forwardRun) news.reversed() else news).map { edge ->
            // The new edges close the moving side back the other way from the run.
            val old = run.edges.first { beside[it] === edge }
            Coedge(edge, along.first { it.edge === old }.forward.not())
        }
        val owner = run.onto
        return listOf(
            Loop(keptSide.mapNotNull { coedge(owner, it) } + along),
            Loop(moving.mapNotNull { coedge(owner, it) } + close),
        )
    }

    /** The run's edges in order from its first corner to its last ([forward]) or back, each run the way that goes. */
    private fun runCoedges(run: Chain, forward: Boolean): List<Coedge> {
        val steps = run.edges.indices.map { i -> Coedge(run.edges[i], run.edges[i].startVertex === run.corners[i]) }
        return if (forward) steps else steps.reversed().map { Coedge(it.edge, !it.forward) }
    }

    private fun Loop.vertices(): Set<Vertex> = coedges.mapTo(LinkedHashSet()) { it.startVertex }

    /**
     * The runs of [body]'s edges to hand over: each edge between a face that moves and one that stays, [stays], lying
     * along a third face that stays and holds a corner at one of its ends, which the moving face moves off by [gap], more
     * than the tolerance, and which the face that stays, run on past the edge that far, stands out of: what the moving
     * face leaves is closed by the third face, not by the one that stays carried on;
     * joined end to end through corners the third face does not hold, and ending at two it does. A run of one edge
     * whose moving face meets the third face at both its ends already is none.
     */
    class Finder(
        private val body: Body,
        private val facesOf: Map<Edge, List<Face>>,
        private val facesAt: Map<Vertex, List<Face>>,
        private val stays: (Face) -> Boolean,
        private val gap: (Face, Vec3) -> Double,
        private val tolerance: Tolerance,
    ) {
        /** Each edge to hand over, with the face that stays beside it and the third face it lies along. */
        private val handed: Map<Edge, Pair<Face, Face>> by lazy {
            body.faces.filterNot(stays).flatMap { it.edges }.distinct().mapNotNull { edge ->
                val faces = facesOf.getValue(edge).takeIf { it.size == 2 && it.count(stays) == 1 }
                val kept = faces?.first(stays)
                val moving = faces?.first { !stays(it) }
                val off = moving?.let { gap(it, edge.midpoint) } ?: 0.0
                val onto = if (kept == null || off <= tolerance.linear) null else ontoOf(edge, kept, off)
                onto?.let { edge to (kept!! to it) }
            }.toMap()
        }

        fun runs(): List<Chain> {
            val used = LinkedHashSet<Edge>()
            return handed.keys.mapNotNull { edge -> if (edge in used) null else runThrough(edge)?.also { used += it.edges } }
        }

        /**
         * The face that stays at an end of [edge], lies along it and crosses [kept] there, [kept] run on [off] past the
         * edge standing out of it; none where there is none.
         */
        private fun ontoOf(edge: Edge, kept: Face, off: Double): Face? {
            val past = pastEdge(edge, kept, off) ?: return null
            return (facesAt.getValue(edge.startVertex) + facesAt.getValue(edge.endVertex)).distinct().firstOrNull { face ->
                face !== kept && stays(face) && outside(face, past) && liesOn(edge, face) && !smoothAlong(edge, kept, face, tolerance)
            }
        }

        /**
         * The point [off] past [edge]'s middle on [kept]'s tangent plane there, square to the edge and away from the
         * face: the face's inside lies to the left of its loop's way along an edge, seen from outside.
         */
        private fun pastEdge(edge: Edge, kept: Face, off: Double): Vec3? {
            val middle = edge.midpoint
            val use = kept.loops.flatMap { it.coedges }.firstOrNull { it.edge === edge } ?: return null
            val along = edge.curve.derivative((edge.start + edge.end) / 2) * if (use.forward) 1.0 else -1.0
            val away = (along cross kept.normalAt(middle)).takeIf { it.length > 0.0 }?.normalized() ?: return null
            return middle + away * off
        }

        private fun outside(face: Face, p: Vec3): Boolean =
            face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0) > tolerance.linear

        private fun liesOn(edge: Edge, face: Face): Boolean = edge.contactWith(face.surface, tolerance).liesOnSurface

        /** The run [edge] is part of, walked back to an end the third face holds and on from there to the other. */
        private fun runThrough(edge: Edge): Chain? {
            val pair = handed.getValue(edge)
            val onto = pair.second
            val back = walked(edge to edge.startVertex, pair).last()
            val walked = walked(back.first to other(back.first, back.second), pair)
            if (inner(back.second, onto) || inner(walked.last().second, onto)) return null
            val run = walked.map { it.first }
            val corners = listOf(back.second) + walked.map { it.second }
            // A moving face that meets the third face at both ends of its one edge already has nothing to hand over to.
            val moving = facesOf.getValue(run.first()).first { !stays(it) }
            val meets = { v: Vertex -> moving.edges.any { (it.startVertex === v || it.endVertex === v) && onto in facesOf.getValue(it) } }
            return if (run.size == 1 && meets(corners.first()) && meets(corners.last())) null else Chain(run, corners, pair.first, onto)
        }

        /** Whether [corner] lies inside a run along [onto]: the third face does not hold it. */
        private fun inner(corner: Vertex, onto: Face): Boolean = onto !in facesAt.getValue(corner)

        /** From [start], an edge and the end it was walked to, each next edge of the run of [pair] and its far end, to an end the third face holds. */
        private fun walked(start: Pair<Edge, Vertex>, pair: Pair<Face, Face>): List<Pair<Edge, Vertex>> =
            generateSequence(start) { (at, end) ->
                val next = handed.keys.singleOrNull { it !== at && handed[it] == pair && (it.startVertex === end || it.endVertex === end) }
                next?.takeIf { inner(end, pair.second) }?.let { more -> more to other(more, end) }
            }.take(handed.size + 1).toList()

        private fun other(edge: Edge, end: Vertex): Vertex = if (edge.startVertex === end) edge.endVertex else edge.startVertex
    }
}
