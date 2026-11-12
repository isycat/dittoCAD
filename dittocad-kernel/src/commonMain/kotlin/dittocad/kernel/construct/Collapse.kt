package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * [body] without the faces a move closes up, [closing], and with the faces round each brought together where it was:
 * how the faces meet once those are gone, not yet where. Every edge and vertex left stands near where the faces it lies
 * between now meet, which is all a [Resurfacing] asks of them before it places them on the moved surfaces.
 *
 * A face that closes up is curved, and the move has taken its radius to nothing or past it: a fillet no larger than
 * the walls of a shell are thick, a hole an offset fills, a pin it eats. Where such a face runs smoothly into a face
 * that stays, along a rail, that face goes on past the rail; every other edge of it shrinks to a point. So a fillet,
 * with a rail either side, closes to one edge between the two faces it rounded, as sharp as before it was rounded; a
 * corner's ball, a hole or a pin, with no rail, closes to a point, and a loop or a face left with no edge goes with it.
 * A flat face closes the same way, its rails given by [railOf]: the edges whose ends have not passed each other.
 */
internal class Collapse(private val body: Body, private val closing: Set<Face>, private val railOf: ((Face, Edge) -> Boolean)? = null) {
    private val facesOf: Map<Edge, List<Face>> =
        body.faces.flatMap { face -> face.loops.flatMap { loop -> loop.coedges.map { it.edge to face } } }
            .groupBy({ it.first }, { it.second })

    /** Vertices brought to one point: each to the one that stands for it. */
    private val standIn = HashMap<Vertex, Vertex>()

    /** Edges shrunk to a point. */
    private val shrunk = HashSet<Edge>()

    /** A fillet's second rail, given up for its first: the rail kept, and whether the two run the same way. */
    private val rails = HashMap<Edge, Pair<Edge, Boolean>>()

    fun result(): Body {
        if (closing.isEmpty()) return body
        closing.forEach(::close)
        val placed = HashMap<Edge, Edge>()
        val faces = body.faces.filterNot { it in closing }.mapNotNull { face ->
            val loops = face.loops.map { loop ->
                Loop(
                    loop.coedges.filterNot { it.edge in shrunk }.map { coedge ->
                        val rail = rails[coedge.edge]
                        val edge = placed.getOrPut(rail?.first ?: coedge.edge) { between(rail?.first ?: coedge.edge) }
                        Coedge(edge, if (rail == null) coedge.forward else coedge.forward == rail.second)
                    },
                )
            }.filter { it.coedges.isNotEmpty() }
            if (loops.isEmpty()) null else Face(face.surface, face.forward, loops, face.name, face.origins)
        }
        return Body(faces)
    }

    private fun standingFor(vertex: Vertex): Vertex = generateSequence(vertex) { standIn[it] }.last()

    private fun join(a: Vertex, b: Vertex) {
        val (first, second) = standingFor(a) to standingFor(b)
        if (first !== second) standIn[second] = first
    }

    /** [edge] between the vertices that now stand for its ends. */
    private fun between(edge: Edge): Edge {
        val (start, end) = standingFor(edge.startVertex) to standingFor(edge.endVertex)
        if (start === end && !edge.isClosed) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a move that closes a face up and brings both ends of an edge beside it together is not built yet",
                listOf(edge.midpoint),
                facesOf.getValue(edge).map { it.name }.distinct(),
                remedy = "use a smaller distance",
            )
        }
        return if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
    }

    /** Whether [face], closing up, runs smoothly along [edge] into a face that stays. */
    private fun isRail(face: Face, edge: Edge): Boolean {
        val other = facesOf.getValue(edge).firstOrNull { it !== face } ?: return false
        val at = edge.midpoint
        return other !in closing && face.normalAt(at).distanceTo(other.normalAt(at)) <= SMOOTH
    }

    private fun close(face: Face) {
        val coedges = face.loops.flatMap { it.coedges }
        // With one rail alone the face closes to a point on it, and the rail with it: a fillet's corner piece between a
        // face that stays and fillets that close.
        val along = coedges.filter { coedge -> railOf?.invoke(face, coedge.edge) ?: isRail(face, coedge.edge) }
            .let { rails -> if (rails.size == 1) emptyList() else rails }
        coedges.filterNot { it in along }.forEach { coedge ->
            shrunk += coedge.edge
            join(coedge.startVertex, coedge.endVertex)
        }
        if (along.isEmpty()) return
        if (along.size != 2) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a move that closes up a face running smoothly into the faces beside it along ${along.size} edges is not built yet",
                listOf(face.bounds.center),
                listOf(face.name),
                remedy = "use a distance smaller than the face's radius",
            )
        }
        val (kept, given) = along
        rails[given.edge] = kept.edge to (kept.forward != given.forward)
        join(kept.startVertex, given.endVertex)
        join(kept.endVertex, given.startVertex)
    }

    private companion object {
        /** How far apart two unit normals may be along an edge for its faces to run smoothly into each other. */
        const val SMOOTH = 1e-4
    }
}
