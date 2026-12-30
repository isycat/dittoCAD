package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

/**
 * [body] with [run] cleared: a run of edges between faces that move and a face that stays, [Run.kept], from a corner
 * where it meets one face that stays, [Run.first], to a corner where it meets another, [Run.last], those two on one
 * surface, the edge between [Run.kept] and each of them running on along one curve across the run's ends. A pin pushed
 * into a disk's rim, its foot up the round along the disk's top edge, comes clear of the round once its foot is under
 * the line the round runs into the rim along: its edges with the round close up, the round's edge with the rim runs on
 * across where the pin stood, and the pin stands on the rim alone.
 *
 * The run's edges go, and one edge between [Run.kept] and the rim's faces, on that curve, joins the run's two end
 * corners, which then hold no moving face. Each corner inside the run, where the moving faces meet each other, is a new
 * corner of theirs on the rim, where a [Resurfacing] places it; the moving faces' edges with the rim that ended at the
 * run's ends end there. Where [Run.first] and [Run.last] are one face, its loop through the two ends parts in two: one
 * closed along the new edge, one by the moving faces' edges meeting at the new corner. Where they are two, as a rim cut
 * in two by the pin and a slot across from it, they become one face under the lower name, answering to both.
 */
internal class ClearedEdges(private val body: Body, private val run: Run, private val meetingAt: (Face, Face, Vec3) -> Vec3?) {
    /**
     * [edges] between moving faces and [kept], [corners] from [first]'s end to [last]'s, one more; [joining] is the
     * edge between [kept] and the rim across the run's ends, from its first corner to its last.
     */
    class Run(val edges: List<Edge>, val corners: List<Vertex>, val kept: Face, val first: Face, val last: Face, val joining: Edge)

    private val gone: Set<Edge> = run.edges.toSet()

    /** The new corner the moving faces meet at on the rim, for the run's first inside corner. */
    private val fresh = run.corners.subList(1, run.corners.size - 1).associateWith { Vertex(it.position) }

    /**
     * Where the moving faces' edges with the rim meet once the run is cleared: the corner the moving faces meet at
     * there, or, where one moving face alone met the kept face, a point between its two edges with the rim, on one
     * curve, which are then made one ([ended]): where the moving face, unmoved, meets the rim run on nearest the run.
     */
    private val meeting: Vertex = fresh.values.firstOrNull() ?: run.edges.single().let { edge ->
        val moving = body.facesOn(edge).first { it !== run.kept }
        Vertex(meetingAt(moving, run.first, edge.midpoint) ?: edge.midpoint)
    }

    /** The corners left between two edges of one curve, made one once placed. */
    val ended: Set<Vertex> get() = if (fresh.isEmpty()) setOf(meeting) else emptySet()

    private val rebuilt = LinkedHashMap<Edge, Edge>()

    /** The edges between a moving face and the rim that end at the new corner: placed where the moved faces meet the rim. */
    val made: Set<Edge> get() = rebuilt.filter { (was, now) ->
        was !== now &&
            (run.first in body.facesOn(was) || run.last in body.facesOn(was))
    }.values.toSet()

    fun result(): Body? {
        val keptLoops = run.kept.loops.map { loop -> Loop(keptLoop(loop)) }
        val rim = rimFace(keptLoops) ?: return null
        val affected = LinkedHashSet<Face>()
        affected += run.kept
        affected += run.first
        affected += run.last
        run.edges.forEach { affected += body.facesOn(it) }
        run.corners.forEach { v -> body.edgesEnding(v).forEach { affected += body.facesOn(it) } }
        val replaced = LinkedHashMap<Face, List<Face>>(affected.size)
        for (face in affected) {
            replaced[face] = when {
                face === run.kept -> listOf(face.withLoops(keptLoops))
                face === run.first || face === run.last -> emptyList()
                else -> listOf(face.withLoops(face.loops.map { loop -> Loop(loop.coedges.filterNot { it.edge in gone }.map(::renewed)) }))
            }
        }
        return carriedBody(body, replaced, listOf(rim))
    }

    /** [loop] of the kept face with the run given up for the joining edge, run as the run was. */
    private fun keptLoop(loop: Loop): List<Coedge> {
        val coedges = loop.coedges
        val size = coedges.size
        val at = coedges.indices.firstOrNull { i -> coedges[i].edge in gone && coedges[(i - 1).mod(size)].edge !in gone }
            ?: return coedges.map(::renewed)
        val ordered = coedges.drop(at) + coedges.take(at)
        val count = ordered.takeWhile { it.edge in gone }.size
        val forward = ordered.first().startVertex === run.joining.startVertex
        return listOf(Coedge(run.joining, forward)) + ordered.drop(count).map(::renewed)
    }

    /** The rim's face or faces made one, its loops through the run's ends joined round the new edge. */
    private fun rimFace(keptLoops: List<Loop>): Face? {
        val (start, end) = run.corners.first() to run.corners.last()
        val firstLoop = run.first.loops.firstOrNull { loop -> loop.coedges.any { it.startVertex === start } }
        val lastLoop = run.last.loops.firstOrNull { loop -> loop.coedges.any { it.startVertex === end } }
        val loops = when {
            firstLoop == null || lastLoop == null -> null
            run.first === run.last -> parted(from(firstLoop, start), end)
            else -> joined(from(firstLoop, start), from(lastLoop, end))
        }
        // The rim runs along the joining edge against the kept face, as two faces sharing an edge do.
        val keptWay = keptLoops.firstNotNullOfOrNull { loop -> loop.coedges.firstOrNull { it.edge === run.joining } }?.forward
        if (loops == null || loops.flatten().any { it.edge === run.joining && it.forward == keptWay }) return null
        val rest = (run.first.loops + run.last.loops).distinct().filterNot { it === firstLoop || it === lastLoop }
        val named = minOf(run.first, run.last, compareBy { it.name })
        val both = if (run.first === run.last) emptySet() else setOf(run.first.name, run.last.name)
        val all = loops.map(::Loop) + rest.map { loop -> Loop(loop.coedges.map(::renewed)) }
        return Face(named.surface, named.forward, all, named.name, run.first.origins + run.last.origins + both - named.name)
    }

    /** [loop]'s coedges from the one that leaves [corner]. */
    private fun from(loop: Loop, corner: Vertex): List<Coedge> {
        val at = loop.coedges.indexOfFirst { it.startVertex === corner }
        return loop.coedges.drop(at) + loop.coedges.take(at)
    }

    /** The joining edge run from [from] to the run's other end. */
    private fun across(from: Vertex): Coedge = Coedge(run.joining, run.joining.startVertex === from)

    /**
     * One rim face's loop, [loop] from the run's first end, parted at its [last] end: the side that leaves an end along
     * the kept face's edge closed along the joining edge, the side that leaves along a moving face's closed at the new
     * corner they meet at.
     */
    private fun parted(loop: List<Coedge>, last: Vertex): List<List<Coedge>>? {
        val cut = loop.indexOfFirst { it.startVertex === last }.takeIf { it > 0 } ?: return null
        val (out, back) = loop.take(cut) to loop.drop(cut)
        val first = run.corners.first()
        return when {
            out.first().edge.touches(run.kept) && !back.first().edge.touches(run.kept) ->
                listOf(out.map(::renewed) + across(last), back.map(::renewed))
            back.first().edge.touches(run.kept) && !out.first().edge.touches(run.kept) ->
                listOf(back.map(::renewed) + across(first), out.map(::renewed))
            else -> null
        }
    }

    /**
     * Two rim faces' loops, each from its own end of the run, made one: the loop that leaves its end along a moving
     * face's edge comes back to it along the kept face's, and goes on along the joining edge into the other loop, which
     * leaves along the kept face's edge and comes back along a moving face's, to the new corner.
     */
    private fun joined(atFirst: List<Coedge>, atLast: List<Coedge>): List<List<Coedge>>? {
        val byKept = { coedges: List<Coedge> -> coedges.first().edge.touches(run.kept) }
        val (first, last) = run.corners.first() to run.corners.last()
        return when {
            !byKept(atFirst) && byKept(atLast) -> listOf(atFirst.map(::renewed) + across(first) + atLast.map(::renewed))
            byKept(atFirst) && !byKept(atLast) -> listOf(atLast.map(::renewed) + across(last) + atFirst.map(::renewed))
            else -> null
        }
    }

    private fun Edge.touches(face: Face): Boolean = face in body.facesOn(this)

    private fun renewed(coedge: Coedge): Coedge = Coedge(renewedEdge(coedge.edge), coedge.forward)

    private fun renewedEdge(edge: Edge): Edge = rebuilt.getOrPut(edge) {
        // A moving face's edge with the rim that ended at an end of the run ends where the moving faces now meet.
        val foot = !edge.touches(run.kept) && edge !== run.joining
        val ends = { v: Vertex -> fresh[v] ?: if (foot && (v === run.corners.first() || v === run.corners.last())) meeting else v }
        val (start, end) = ends(edge.startVertex) to ends(edge.endVertex)
        if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
    }

    /**
     * The runs of [body] to clear: each edge between a face that moves and one that stays, [stays], joined end to end
     * through corners only moving faces and the kept face hold, ending at two corners of three faces where a face that
     * stays meets the kept face, the two on one surface, along an edge whose curve runs across the run's ends clear of
     * every moved surface, [moved]. The first found, or none.
     */
    class Finder(
        private val body: Body,
        private val facesOf: Map<Edge, List<Face>>,
        private val facesAt: Map<Vertex, List<Face>>,
        private val stays: (Face) -> Boolean,
        private val moved: (Face) -> Surface,
        private val tolerance: Tolerance,
    ) {
        fun run(moving: List<Face>): Run? {
            val tried = LinkedHashSet<Edge>()
            for (face in moving) {
                MoveWork.movingFacesAsked++
                for (edge in face.edges) {
                    if (edge in tried) continue
                    val found = runThrough(edge)
                    found?.let { return it }
                    tried += edge
                }
            }
            return null
        }

        private fun keptOf(edge: Edge): Face? = facesOf.getValue(edge).takeIf { it.size == 2 && it.count(stays) == 1 }?.first(stays)

        private fun runThrough(edge: Edge): Run? {
            val kept = keptOf(edge) ?: return null
            val back = walk(edge to edge.startVertex, kept).last()
            val forth = walk(back.first to other(back.first, back.second), kept)
            val corners = listOf(back.second) + forth.map { it.second }
            val edges = forth.map { it.first }
            val (first, last) = rimAt(corners.first(), kept) to rimAt(corners.last(), kept)
            val rims = first != null && last != null && (first === last || coincident(first, last, tolerance))
            val joining = if (rims && !inner(corners.first(), kept) && !inner(corners.last(), kept)) {
                joining(corners.first(), corners.last(), kept, first!!)
            } else {
                null
            }
            return joining?.takeIf { clear(edges, it) }?.let { Run(edges, corners, kept, first!!, last!!, it) }
        }

        /**
         * Whether a corner lies inside a run along [kept]: moving faces meet each other there on the kept face. A point
         * between two edges of one moving face on it is no such corner.
         */
        private fun inner(corner: Vertex, kept: Face): Boolean =
            facesAt.getValue(corner).let { at -> at.all { it === kept || !stays(it) } && at.count { !stays(it) } > 1 }

        /** From [start], an edge and the end it was walked to, each next edge with [kept] and its far end, to an end of the run. */
        private fun walk(start: Pair<Edge, Vertex>, kept: Face): List<Pair<Edge, Vertex>> {
            val out = ArrayList<Pair<Edge, Vertex>>()
            val seen = LinkedHashSet<Edge>()
            var current: Pair<Edge, Vertex>? = start
            while (current != null && seen.add(current.first)) {
                out.add(current)
                val (at, end) = current
                val next = if (inner(end, kept)) body.edgesEnding(end).singleOrNull { it !== at && keptOf(it) === kept } else null
                current = next?.let { more -> more to other(more, end) }
            }
            return out
        }

        /**
         * Whether every moving face of [edges], moved, keeps clear of [joining], which lay behind it unmoved: none crosses
         * or touches it, all lie off it. A joining run round the far side of a curve, out of the body, is none.
         */
        private fun clear(edges: List<Edge>, joining: Edge): Boolean =
            edges.flatMap { facesOf.getValue(it) }.filterNot(stays).distinct().all { face ->
                val contact = curveSurfaceContact(joining.curve, joining.start, joining.end, moved(face), tolerance)
                contact.parameters.isEmpty() && !contact.liesOnSurface && outside(face, moved(face), joining.midpoint) &&
                    outside(face, face.surface, joining.midpoint, -1.0)
            }

        /** Whether [p] stands out of [face] were it on [surface], or behind it where [side] is -1. */
        private fun outside(face: Face, surface: Surface, p: Vec3, side: Double = 1.0): Boolean =
            surface.signedDistance(p) * (if (face.forward) side else -side) > tolerance.linear

        /** The one face that stays at [corner] other than [kept]; the rest there move. */
        private fun rimAt(corner: Vertex, kept: Face): Face? = facesAt.getValue(corner).filter { it !== kept && stays(it) }.singleOrNull()

        /**
         * The edge from [start] to [end] on the curve [kept] and [rim] meet along at [start], the way that does not run
         * back along that edge: none where the curve does not pass [end].
         */
        private fun joining(start: Vertex, end: Vertex, kept: Face, rim: Face): Edge? {
            val along = body.edgesEnding(start).firstOrNull { e -> facesOf.getValue(e).let { kept in it && rim in it } }
            val curve = along?.curve ?: return null
            val (from, to) = curve.parameter(start.position) to curve.parameter(end.position)
            val own = { t: Double ->
                listOf(0.0, curve.period ?: 0.0, -(curve.period ?: 0.0)).any { shift ->
                    t + shift in
                        along.start..along.end
                }
            }
            val span = spansBetween(curve, from, to).firstOrNull { (a, b) -> !own((a + b) / 2) }
            return when {
                span == null || curve.point(to).distanceTo(end.position) > tolerance.linear -> null
                span.second > span.first -> Edge(curve, span.first, span.second, start, end)
                else -> Edge(curve, span.second, span.first, end, start)
            }
        }

        private fun spansBetween(curve: Curve, from: Double, to: Double): List<Pair<Double, Double>> {
            val period = curve.period ?: return listOf(from to to)
            val ahead = if (to > from) to else to + period
            val behind = if (to < from) to else to - period
            return listOf(from to ahead, from to behind)
        }

        private fun other(edge: Edge, end: Vertex): Vertex = if (edge.startVertex === end) edge.endVertex else edge.startVertex
    }
}
