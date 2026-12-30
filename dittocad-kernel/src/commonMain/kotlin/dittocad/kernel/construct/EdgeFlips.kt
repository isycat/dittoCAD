package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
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
 * [body] with each edge of [flips] given up for the edge the faces at its ends now meet on. A move can take the two
 * corners of a short edge between faces A and B past each other while neither face closes: two rim chamfers at a blunt
 * corner, once the wall's offset is wider than the corner's turn. Each end of such an edge holds one more face, C at
 * one end and D at the other; A and B part there, and C and D meet between them. The edge goes, each of its ends splits
 * into a corner of A, C and D and one of B, C and D, and a new edge on C and D runs between those two. [placed] gives
 * where three faces meet, unmoved and moved: each new corner stands where its faces meet unmoved, as every other corner
 * of the body does, and a [Resurfacing] then places it on the moved surfaces; faces that meet only once moved, as two
 * eased bands either side of a sharp corner, stand where they meet moved. The new edge lies where C and D meet unmoved
 * and runs the way it runs once moved, from the corner of the face C's loop comes in on. Where the two new corners come
 * to one point, all four faces meet there: the edge closes to it, and no new edge is made.
 */
internal class EdgeFlips(
    private val body: Body,
    private val flips: List<Edge>,
    private val placed: (List<Face>, Edge) -> Pair<Vec3, Vec3>,
    private val tolerance: Tolerance,
) {
    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    private val facesAt: Map<Vertex, List<Face>> = facesAtVertices(body)

    /** Where an edge's end goes: keyed by the edge and the vertex it ended at. */
    private val endsAt = LinkedHashMap<Pair<Edge, Vertex>, Vertex>()

    /** The coedges each new edge is used by, by the coedge each comes after in its loop. */
    private val after = LinkedHashMap<Coedge, Coedge>()

    /** The edges made, each on no curve yet: a line between its corners until a [Resurfacing] finds where its faces meet. */
    val made: Set<Edge> get() = after.values.mapTo(LinkedHashSet()) { it.edge }

    fun result(): Body {
        flips.forEach(::flip)
        val gone = flips.toSet()
        val made = LinkedHashMap<Edge, Edge>()
        val rebuilt = { edge: Edge ->
            made.getOrPut(edge) {
                val start = endsAt[edge to edge.startVertex] ?: edge.startVertex
                val end = endsAt[edge to edge.endVertex] ?: edge.endVertex
                if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
            }
        }
        val touched = flips.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            .flatMapTo(LinkedHashSet()) { facesAt.getValue(it) }
        val changed = touched.associateWith { face ->
            val loops = face.loops.map { loop ->
                Loop(
                    loop.coedges.filterNot { it.edge in gone }.flatMap { coedge ->
                        listOfNotNull(Coedge(rebuilt(coedge.edge), coedge.forward), after[coedge])
                    },
                )
            }
            listOf(face.withLoops(loops))
        }
        return if (changed.isEmpty()) body else carriedBody(body, changed, emptyList())
    }

    private fun flip(edge: Edge) {
        val (a, b) = facesOf.getValue(edge)
        val (first, second) = edge.startVertex to edge.endVertex
        val c = third(first, a, b)
        val d = third(second, a, b)
        val meetings = mapOf(a to placed(listOf(a, c, d), edge), b to placed(listOf(b, c, d), edge))
        val one = (meetings.getValue(a).second - meetings.getValue(b).second).length <= tolerance.linear
        val corners = if (one) {
            Vertex(meetings.getValue(a).first).let { at -> mapOf(a to at, b to at) }
        } else {
            meetings.mapValues { Vertex(it.value.first) }
        }
        // Every other edge that ended at either end now ends at the new corner of whichever of A and B it lies on.
        listOf(first, second).forEach { end ->
            body.edgesEnding(end).filter { it !== edge }.forEach { other ->
                val on = facesOf.getValue(other).firstNotNullOfOrNull(corners::get) ?: refuse(edge)
                endsAt[other to end] = on
            }
        }
        if (one) return
        // The new edge runs on C from the corner of the face C's loop comes in on to the corner of the face it leaves
        // on, and on D the other way round.
        val (inC, outC) = turn(c, first)
        val (inD, outD) = turn(d, second)
        val (x, y) = other(inC.edge, c) to other(outC.edge, c)
        if (other(inD.edge, d) !== y || other(outD.edge, d) !== x) refuse(edge)
        // It runs the way it runs once moved: unmoved, where C and D would meet, its corners lie the other way round.
        val chord = meetings.getValue(y).second - meetings.getValue(x).second
        if (chord.length == 0.0) refuse(edge)
        val way = chord.normalized()
        val from = corners.getValue(x)
        val reach = (corners.getValue(y).position - from.position) dot way
        val made = Edge(Line(from.position, way), minOf(0.0, reach), maxOf(0.0, reach), from, corners.getValue(y))
        after[inC] = Coedge(made, true)
        after[inD] = Coedge(made, false)
    }

    /** The face at [vertex] other than [a] and [b]. */
    private fun third(vertex: Vertex, a: Face, b: Face): Face = facesAt.getValue(vertex).single { it !== a && it !== b }

    /** The face [edge] lies on besides [face]. */
    private fun other(edge: Edge, face: Face): Face = facesOf.getValue(edge).single { it !== face }

    /** The coedges of [face]'s loop that come into [vertex] and leave it. */
    private fun turn(face: Face, vertex: Vertex): Pair<Coedge, Coedge> {
        val loop = face.loops.single { loop -> loop.coedges.any { it.endVertex === vertex } }.coedges
        val index = loop.indexOfFirst { it.endVertex === vertex }
        return loop[index] to loop[(index + 1) % loop.size]
    }

    private fun refuse(edge: Edge): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "an edge whose corners a move takes past each other could not be given up for one between the faces at its ends",
        listOf(edge.midpoint),
        facesOf.getValue(edge).map { it.name },
    )

    companion object {
        /**
         * Whether [edge] can be flipped: it is open, lies between two faces that each keep three edges or
         * more without it, and each of its ends holds exactly one more face, a different one at each end.
         */
        fun flippable(edge: Edge, facesOf: Map<Edge, List<Face>>, facesAt: Map<Vertex, List<Face>>): Boolean {
            val faces = facesOf.getValue(edge)
            if (edge.isClosed || faces.size != 2 || faces[0] === faces[1]) return false
            val ends = listOf(edge.startVertex, edge.endVertex).map { end -> facesAt.getValue(end).filter { it !in faces } }
            val loopsKept = faces.all { face ->
                face.loops.single { loop -> loop.coedges.any { it.edge === edge } }.coedges.size > MIN_KEPT
            }
            return loopsKept && ends.all { it.size == 1 } && ends[0][0] !== ends[1][0] &&
                listOf(edge.startVertex, edge.endVertex).all { facesAt.getValue(it).size == CORNER }
        }

        /** The edges a face keeps once one goes, at fewest, and the faces at a plain corner. */
        private const val MIN_KEPT = 3
        private const val CORNER = 3
    }
}

/** Each edge of [body] with the faces it lies on. */
internal fun facesOfEdges(body: Body): Map<Edge, List<Face>> = body.facesOf

/** Each vertex of [body] with the faces round it. */
internal fun facesAtVertices(body: Body): Map<Vertex, List<Face>> = body.facesAt
