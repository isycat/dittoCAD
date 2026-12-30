package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.floor

/**
 * [body] with each edge of [merges] given up where the face at both its ends has come through between its two faces.
 * A move can bring the two corners of an edge between faces A and B together while both hold the same third face C:
 * a cone's flat top, drawn up, leaves the back wall of a notch cut into the cone's side, and the cone then runs on
 * between the two. The edge goes with both its corners. What came into one corner on a face runs on as what left the
 * other on it: the two edges of A and C either side become one edge, and so do the two of B and C, and a loop of C that
 * went through both corners parts in two. An edge so made that comes back to where it starts closes on itself, on the
 * curve its pieces lay on, with a corner of its own; any other lies between the corners its pieces kept: on the curve
 * they lay on where both its faces stay ([stays]), else [made] names it for a [Resurfacing] to find where they meet.
 */
internal class EdgeMerges(
    private val body: Body,
    private val merges: List<Edge>,
    private val tolerance: Tolerance,
    private val stays: (Face) -> Boolean = { false },
) {
    private val gone: Set<Edge> = merges.toSet()

    /** The other corner of the edge that goes at each corner that goes with it. */
    private val across: Map<Vertex, Vertex> = merges.flatMap {
        listOf(it.startVertex to it.endVertex, it.endVertex to it.startVertex)
    }.toMap()

    /** The edge made of each run of edges, by the edges of the run. */
    private val joined = LinkedHashMap<Set<Edge>, Edge>()

    /** The edges made that lie between two corners, on no curve yet: where their two faces meet is found for them. */
    val made: Set<Edge> get() = joined.values.filterNot { it.isClosed || it in onward }.toSet()

    /** The edges made that run on along the curve of their pieces. */
    private val onward = LinkedHashSet<Edge>()

    fun result(): Body {
        val touched = across.keys.flatMapTo(LinkedHashSet()) { body.facesAt[it].orEmpty() }.sortedWith(body.inBodyOrder)
        val changed = LinkedHashMap<Face, List<Face>>()
        touched.forEach { face ->
            val loops = loopsOf(face)
            if (loops !== face.loops) changed[face] = listOf(face.withLoops(loops))
        }
        return if (changed.isEmpty()) body else carriedBody(body, changed, emptyList())
    }

    /**
     * [face]'s loops with what comes into a corner that goes run on as what leaves the other: its coedges in runs, each
     * run one coedge, each followed by the run that starts with what followed its last.
     */
    private fun loopsOf(face: Face): List<Loop> {
        val kept = face.loops.flatMap { it.coedges }.filterNot { it.edge in gone }
        if (kept.none { it.startVertex in across || it.endVertex in across }) return face.loops
        val next = face.loops.flatMap { loop ->
            loop.coedges.indices.map { loop.coedges[it] to loop.coedges[(it + 1) % loop.coedges.size] }
        }.toMap()
        val leaving = kept.filter { it.startVertex in across }.associateBy { it.startVertex }
        val onwards = { coedge: Coedge -> across[coedge.endVertex]?.let { leaving[it] ?: refuse(coedge.edge) } }
        val heads = kept.filter { it.startVertex !in across }
        val runs = heads.map { head -> generateSequence(head, onwards).toList() }
        val rings = (kept - runs.flatten().toSet()).let { rest ->
            generateSequence(rest to emptyList<List<Coedge>>()) { (left, found) ->
                left.firstOrNull()?.let { first ->
                    val ring = generateSequence(first) { at -> onwards(at)?.takeIf { it != first } }.toList()
                    (left - ring.toSet()) to (found + listOf(ring))
                }
            }.last().second
        }
        val used = runs.associate { run -> run.first() to coedgeOf(run, closed = false) }
        val after = runs.associate { run -> run.first() to next.getValue(run.last()) }
        val loops = generateSequence(heads to emptyList<Loop>()) { (left, found) ->
            left.firstOrNull()?.let { first ->
                val round = generateSequence(first) { at -> after.getValue(at).takeIf { it != first } }.toList()
                (left - round.toSet()) to (found + Loop(round.map(used::getValue)))
            }
        }.last().second
        return loops + rings.map { Loop(listOf(coedgeOf(it, closed = true))) }
    }

    /** The one coedge [run] becomes: itself where it is one edge between two corners that stay, else the edge made of it. */
    private fun coedgeOf(run: List<Coedge>, closed: Boolean): Coedge {
        if (run.size == 1 && !closed) return run.single()
        val edges = run.map { it.edge }
        val first = run.first()
        val edge = joined.getOrPut(edges.toSet()) { if (closed) ring(edges) else between(first.startVertex, run.last().endVertex, edges) }
        return Coedge(edge, if (closed) first.forward else first.startVertex === edge.startVertex)
    }

    /** The edge [edges] become between [from] and [to], on the line between them until its faces' meeting is found. */
    private fun between(from: Vertex, to: Vertex, edges: List<Edge>): Edge {
        val chord = to.position - from.position
        if (from === to || chord.length <= tolerance.linear) refuse(edges.first())
        if (body.facesOn(edges.first()).all(stays)) alongCurve(from, to, edges)?.let { return it.also(onward::add) }
        return Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
    }

    /** The edge [edges] become from [from] to [to] along the closed curve they all lie on; null where they lie on none. */
    private fun alongCurve(from: Vertex, to: Vertex, edges: List<Edge>): Edge? {
        val first = edges.first()
        val period = first.curve.period?.takeIf { edges.all { it.curve.coincidesWith(first.curve, tolerance) } } ?: return null
        val round = { by: Double -> by - floor(by / period) * period }
        val other = first.curve.parameter(to.position)
        return if (first.startVertex === from) {
            Edge(first.curve, first.start, first.start + round(other - first.start), from, to)
        } else {
            Edge(first.curve, first.end - round(first.end - other), first.end, to, from)
        }
    }

    /** The edge [edges], which lie on one curve that closes on itself, become: once round it from the first's start. */
    private fun ring(edges: List<Edge>): Edge {
        val first = edges.first()
        val period = first.curve.period?.takeIf { edges.all { it.curve.coincidesWith(first.curve, tolerance) } } ?: refuse(first)
        val corner = Vertex(first.curve.point(first.start))
        return Edge(first.curve, first.start, first.start + period, corner, corner)
    }

    private fun refuse(edge: Edge): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "the edges either side of one a move closes up could not be made one",
        listOf(edge.midpoint),
    )

    companion object {
        /**
         * Whether [edge] can be given up so: it is open, lies between two faces, and each of its ends is a corner of
         * those two and one more face, the same at both.
         */
        fun mergeable(edge: Edge, facesOf: Map<Edge, List<Face>>, facesAt: Map<Vertex, List<Face>>): Boolean {
            val faces = facesOf.getValue(edge)
            if (edge.isClosed || faces.size != 2 || faces[0] === faces[1]) return false
            val ends = listOf(edge.startVertex, edge.endVertex).map { end -> facesAt.getValue(end).filter { it !in faces } }
            return ends.all { it.size == 1 } && ends[0][0] === ends[1][0]
        }
    }
}
