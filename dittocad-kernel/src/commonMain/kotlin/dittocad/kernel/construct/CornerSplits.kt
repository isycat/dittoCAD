package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * [body] with each of [corners], a corner of four faces whose moved surfaces no longer meet at one point, split in two
 * with a new edge between two faces across it that did not meet there. A cone's apex on a flat face, with flat faces
 * either side along two of its lines, is such a corner: moved in, the cone's apex sinks below the flat face, which then
 * meets the cone round a small circle, and the faces either side end on that circle where they touch the cone.
 *
 * Round the corner the faces go A, B, C, D. Split across A and C, it becomes a corner of A, B and C and one of C, D and
 * A, the edges between B and its neighbours going to the first and those between D and its neighbours to the second,
 * with a new edge on A and C between them; across B and D the same way round. [placed] says where three faces now
 * meet, null where they do not, and whether the fourth face's surface keeps that point; the split is one whose two new
 * corners are both placed, the one whose corners are kept where both are. A fourth face's surface may lie beyond the
 * face itself, as a cone's apex does above a flat face it has sunk below, so a corner it does not keep may still stand.
 * The new corners stand where they now lie, and the new edge runs between them, which is all a [Resurfacing] asks
 * before it places them on the moved surfaces again.
 */
internal class CornerSplits(
    private val body: Body,
    private val corners: Collection<Vertex>,
    private val placed: (List<Face>, Face) -> Pair<Vec3, Boolean>?,
    private val tolerance: Tolerance,
    private val peeled: Int = 0,
) {
    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    private val facesAt: Map<Vertex, List<Face>> = facesAtVertices(body)

    /** Where an edge's end goes: keyed by the edge and the vertex it ended at. */
    private val endsAt = HashMap<Pair<Edge, Vertex>, Vertex>()

    /** The new edges' uses, by the coedge each comes after in its loop. */
    private val after = HashMap<Coedge, Coedge>()

    /** The edges made between the corners each split leaves, on no curve yet: where their two faces meet is found for them. */
    val made: Set<Edge> get() = between

    private val between = HashSet<Edge>()

    fun result(): Body {
        corners.forEach(::split)
        val made = HashMap<Edge, Edge>()
        val rebuilt = { edge: Edge ->
            made.getOrPut(edge) {
                val start = endsAt[edge to edge.startVertex] ?: edge.startVertex
                val end = endsAt[edge to edge.endVertex] ?: edge.endVertex
                if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
            }
        }
        return Body(
            body.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.flatMap { listOfNotNull(Coedge(rebuilt(it.edge), it.forward), after[it]) })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    /**
     * The ways a corner of five faces or more may be split: one face of it, B, taken to a corner of its own with A and
     * C either side of it, a new edge on A and C between that and the corner left to the rest, which splits again in
     * its turn. A fillet that ended on several faces at once leaves such a corner when it closes. Each way is the
     * number to make this with as [peeled], those whose new corner every other face keeps first.
     */
    private fun peels(corner: Vertex): List<Int> {
        val round = round(corner)
        return round.indices.mapNotNull { at ->
            val (three, rest) = peelAt(round, at)
            val found = rest.map { tried { placed(three, it) } }
            at.takeIf { found.none { it == null || it.first.distanceTo(corner.position) <= tolerance.linear } }
                ?.let { it to found.all { kept -> kept?.second == true } }
        }.sortedByDescending { it.second }.map { it.first }
    }

    private fun peelAt(round: List<Face>, at: Int): Pair<List<Face>, List<Face>> =
        round.indices.map { round[(at + it) % round.size] }.let { it.take(CORNER) to it.drop(CORNER) }

    private fun peel(corner: Vertex, round: List<Face>) {
        val (three, rest) = peelAt(round, peeled)
        val (a, b, c) = three
        val found = tried { placed(three, rest.first()) }?.first ?: refuse(corner)
        val one = Vertex(found)
        edgesAt(corner).filter { b in facesOf.getValue(it) }.forEach { endsAt[it to corner] = one }
        val chord = found - corner.position
        val made = Edge(Line(corner.position, chord.normalized()), 0.0, chord.length, corner, one)
        between += made
        listOf(a, c).forEach { face ->
            val coming = face.loops.flatMap { it.coedges }.first { it.endVertex === corner }
            // Coming in beside B it arrives at the new corner, and the new edge takes it back to the one left.
            after[coming] = Coedge(made, b !in facesOf.getValue(coming.edge))
        }
    }

    private fun split(corner: Vertex) {
        val round = round(corner)
        if (round.size > SPLIT) return peel(corner, round)
        val splits = listOf(0, 1).mapNotNull { i ->
            val (a, b, c, d) = listOf(i, i + 1, i + 2, i + 3).map { round[it % round.size] }
            // A search that runs off where nothing meets places no corner.
            val one = tried { placed(listOf(a, b, c), d) }
            val other = tried { placed(listOf(c, d, a), b) }
            if (one == null || other == null || one.first.distanceTo(other.first) == 0.0) null else Triple(listOf(a, b, c, d), one, other)
        }
        // Where both ways meet, the way whose corners the fourth faces keep.
        val (across, kept, alsoKept) = splits.maxByOrNull { (_, one, other) -> if (one.second && other.second) 1 else 0 } ?: refuse(corner)
        val (first, second) = kept.first to alsoKept.first
        val (a, b, c, d) = across
        val (one, other) = Vertex(first) to Vertex(second)
        // Each edge at the corner lies between two faces next to each other round it: those beside B go to the first
        // new corner, those beside D to the second.
        edgesAt(corner).forEach { edge -> endsAt[edge to corner] = if (b in facesOf.getValue(edge)) one else other }
        val chord = second - first
        val made = Edge(Line(first, chord.normalized()), 0.0, chord.length, one, other)
        // Between two pieces of one surface no meeting of surfaces is there to find: the edge is the line between its
        // corners, where that lies on the surface, as along a cone.
        if (!coincident(a, c, tolerance)) {
            between += made
        } else if (abs(a.surface.signedDistance(made.midpoint)) > tolerance.linear) {
            refuse(corner)
        }
        listOf(a, c).forEach { face ->
            val loop = face.loops.single { loop -> loop.coedges.any { it.endVertex === corner } }.coedges
            val coming = loop.first { it.endVertex === corner }
            // Coming in beside D it arrives at the second corner, and the new edge takes it on to the first.
            val fromSecond = d in facesOf.getValue(coming.edge)
            after[coming] = Coedge(made, !fromSecond)
        }
    }

    /**
     * The faces round [corner] in order, each sharing an edge at it with the next. Where a face comes to the corner
     * twice, or an edge has it on both sides, as a seam's, the way round is not told by the faces alone: refused.
     */
    private fun round(corner: Vertex): List<Face> {
        val faces = facesAt.getValue(corner)
        val edges = edgesAt(corner)
        if (faces.size < SPLIT || edges.size != faces.size) refuse(corner)
        return generateSequence(faces.first() to edges.first { faces.first() in facesOf.getValue(it) }) { (face, edge) ->
            val next = facesOf.getValue(edge).singleOrNull { it !== face } ?: refuse(corner)
            next to (edges.singleOrNull { it !== edge && next in facesOf.getValue(it) } ?: refuse(corner))
        }.take(faces.size).map { it.first }.toList().also { if (it.distinct().size != faces.size) refuse(corner) }
    }

    private fun edgesAt(corner: Vertex): List<Edge> = body.edges.filter { it.startVertex === corner || it.endVertex === corner }

    private fun refuse(corner: Vertex): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a corner whose faces' offsets no longer meet at one point could not be split in two",
        listOf(corner.position),
        facesAt.getValue(corner).map { it.name },
    )

    companion object {
        /** The faces at a corner that splits. */
        const val SPLIT = 4

        /** [body] with one face taken off [corner] to a corner of its own, and the edge made, each way it may be ([peels]). */
        fun peeling(
            body: Body,
            corner: Vertex,
            placed: (List<Face>, Face) -> Pair<Vec3, Boolean>?,
            tolerance: Tolerance,
        ): List<() -> Pair<Body, Set<Edge>>> = CornerSplits(body, listOf(corner), placed, tolerance).peels(corner).map { at ->
            { CornerSplits(body, listOf(corner), placed, tolerance, at).let { it.result() to it.made } }
        }

        /** How many faces a corner has that splits a face at a time: a fillet's two sides and the three faces its end stood on. */
        const val PEELED = 5

        /** The faces at a corner taken off one that splits. */
        private const val CORNER = 3
    }
}
