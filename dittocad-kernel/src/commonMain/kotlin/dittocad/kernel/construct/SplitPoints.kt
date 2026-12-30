package dittocad.kernel.construct

import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.closedBand
import kotlin.math.abs

/**
 * The points part way along an edge, where a file writes it in pieces: two edges end there, both between the same two
 * faces, so nothing says where along the edge the point lies. A move that takes the edge's own corner past such a point
 * leaves the edge running back on itself, though its faces meet along it as before. The points of such a run are
 * spread between its corners again.
 */
internal class SplitPoints(
    private val edgesAt: (Vertex) -> List<Edge>,
    private val facesOf: (Edge) -> List<Face>,
    private val surfaceOf: (Face) -> Surface,
    private val tolerance: Tolerance,
) {
    internal class Spread(val vertices: Map<Vertex, Vertex>, private val moved: Set<Vertex>, private val tolerance: Tolerance) {
        internal val movedVertices: Set<Vertex> get() = moved

        /** Whether the moved [from] and [to] have passed each other, or met. */
        fun passed(from: Vertex, to: Vertex): Boolean {
            val was = to.position - from.position
            val now = vertices.getValue(to).position - vertices.getValue(from).position
            return (now dot was) <= tolerance.linear * was.length
        }

        // Only a band whose ends already meet can close without a moved corner.
        fun faces(body: Body): List<Face> {
            val candidates = moved.flatMapTo(LinkedHashSet()) { body.facesAt.getValue(it) }
            if (!body.ranksHeld.isInitialized()) return body.faces.filter { it in candidates || it.closedBand }
            body.ranksHeld.value.runs?.bandsWithin(tolerance.linear)?.let { candidates += it }
            return candidates.sortedWith(body.inBodyOrder)
        }

        // Every face of a changed edge touches a moved corner, including the first face in body order.
        fun edges(faces: List<Face>): List<Edge> = faces.asSequence().flatMap { it.edges.asSequence() }
            .filter { it.startVertex in moved || it.endVertex in moved }.distinct().toList()
    }

    /** The corners as moved in [placed], the points of each run one of whose corners has passed the next laid between its ends. */
    fun spread(placed: Map<Vertex, Vertex>): Spread {
        val moved = LinkedHashSet<Vertex>()
        val again = LinkedHashMap<Vertex, Vertex>()
        val seen = LinkedHashSet<Vertex>()
        placed.forEach { (vertex, at) ->
            if (at !== vertex) moved += vertex
            if (vertex !in seen && splits(vertex)) {
                val run = runThrough(vertex)
                seen += run
                if (run.first() !== run.last() && run.zipWithNext().any { (a, b) -> passed(a, b, placed) }) again += between(run, placed)
            }
        }
        moved += again.keys
        return Spread(if (again.isEmpty()) placed else placed + again, moved, tolerance)
    }

    private fun splits(vertex: Vertex): Boolean {
        val edges = edgesAt(vertex).distinct()
        if (edges.size != 2 || edges.any { it.isClosed }) return false
        val (one, other) = edges.map { facesOf(it).toSet() }
        return one.size == 2 && one == other
    }

    /** The points either way along the edge [vertex] splits, its two corners first and last. */
    private fun runThrough(vertex: Vertex): List<Vertex> {
        val (back, on) = edgesAt(vertex).distinct().map { first ->
            generateSequence(vertex to first) { (at, edge) ->
                val next = if (edge.startVertex === at) edge.endVertex else edge.startVertex
                if (next === vertex || !splits(next)) null else next to edgesAt(next).first { it !== edge }
            }.map { (at, edge) -> if (edge.startVertex === at) edge.endVertex else edge.startVertex }.toList()
        }
        return back.reversed() + vertex + on
    }

    private fun passed(a: Vertex, b: Vertex, placed: Map<Vertex, Vertex>): Boolean =
        ((placed.getValue(b).position - placed.getValue(a).position) dot (b.position - a.position)) <= 0.0

    /** The points of [run] at even steps between its moved corners, on the two faces as they now lie; none where one finds no place. */
    private fun between(run: List<Vertex>, placed: Map<Vertex, Vertex>): Map<Vertex, Vertex> {
        val (from, to) = placed.getValue(run.first()).position to placed.getValue(run.last()).position
        val moved = facesOf(edgesAt(run[1]).first()).map(surfaceOf)
        return (1 until run.lastIndex).associate { at ->
            val place = settled(moved, from + (to - from) * (at.toDouble() / run.lastIndex))
            if (moved.any { abs(it.signedDistance(place)) > tolerance.linear }) return emptyMap()
            run[at] to Vertex(place)
        }
    }
}
