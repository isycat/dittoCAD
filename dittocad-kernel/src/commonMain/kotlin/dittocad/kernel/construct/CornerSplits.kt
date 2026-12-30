package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.hasBorder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/**
 * [body] with each of [corners], a corner of four faces whose moved surfaces no longer meet at one point, split in two
 * with a new edge between two faces across it that did not meet there. A cone's apex on a flat face, with flat faces
 * either side along two of its lines, is such a corner: moved in, the cone's apex sinks below the flat face, which then
 * meets the cone round a small circle, and the faces either side end on that circle where they touch the cone.
 *
 * Round the corner the faces go A, B, C, D. Split across A and C, it becomes a corner of A, B and C and one of C, D and
 * A, the edges between B and its neighbours going to the first and those between D and its neighbours to the second,
 * with a new edge on A and C between them; across B and D the same way round. [placed] says where three faces of a
 * corner now meet, null where they do not, and whether the fourth face's surface keeps that point; the split is one
 * whose two new corners are both placed, the one whose corners are kept where both are. A fourth face's surface may lie beyond the
 * face itself, as a cone's apex does above a flat face it has sunk below, so a corner it does not keep may still stand.
 * The new corners stand where they now lie, and the new edge runs between them, which is all a [Resurfacing] asks
 * before it places them on the moved surfaces again.
 */
internal class CornerSplits(
    private val body: Body,
    private val corners: Collection<Vertex>,
    private val placed: (Vertex, List<Face>, Face) -> Pair<Vec3, Boolean>?,
    private val tolerance: Tolerance,
    private val peeled: Map<Vertex, Int> = emptyMap(),
    private val seams: Seams? = null,
    private val stood: (Vertex, List<Face>) -> Boolean = { _, _ -> false },
) {
    /** The face [at] its turn round a corner taken off: whether every other face has [kept] the new corner, how far it lies [past] a border. */
    private class Peel(val at: Int, val kept: Boolean, val past: Double, val stood: Boolean, val tip: Boolean = false)

    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    private val facesAt: Map<Vertex, List<Face>> = facesAtVertices(body)

    /** Where an edge's end goes: keyed by the edge and the vertex it ended at. */
    private val endsAt = LinkedHashMap<Pair<Edge, Vertex>, Vertex>()

    /** The new edges' uses, by the coedge each comes after in its loop. */
    private val after = LinkedHashMap<Coedge, Coedge>()

    /** The edges made between the corners each split leaves, on no curve yet: where their two faces meet is found for them. */
    val made: Set<Edge> get() = between

    private val between = LinkedHashSet<Edge>()

    fun result(): Body {
        corners.forEach(::split)
        val made = LinkedHashMap<Edge, Edge>()
        val rebuilt = { edge: Edge ->
            made.getOrPut(edge) {
                val start = endsAt[edge to edge.startVertex] ?: edge.startVertex
                val end = endsAt[edge to edge.endVertex] ?: edge.endVertex
                if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
            }
        }
        val touched = corners.flatMapTo(LinkedHashSet()) { facesAt.getValue(it) }
        MoveWork.surfacesRead += touched.size
        val changed = touched.associateWith { face ->
            val loops = face.loops.map { loop ->
                if (loop.coedges.any { rebuilt(it.edge) !== it.edge || it in after }) {
                    Loop(loop.coedges.flatMap { listOfNotNull(Coedge(rebuilt(it.edge), it.forward), after[it]) })
                } else {
                    loop
                }
            }
            listOf(face.withLoops(loops))
        }
        return carriedBody(body, changed, emptyList())
    }

    /**
     * The ways a corner of five faces or more may be split: one face of it, B, taken to a corner of its own with A and
     * C either side of it, a new edge on A and C between that and the corner left to the rest, which splits again in
     * its turn. A fillet that ended on several faces at once leaves such a corner when it closes. Each way is the
     * number to make this with as [peeled], those whose new corner every other face keeps first, and of those the ones
     * whose three faces [stood] at a corner of their own before: the face taken off keeps the corner it had, where another way
     * would run a face on over the gap, as a chamfer's next piece over the piece deleted beside it.
     */
    private fun peels(corner: Vertex): List<Int> {
        val round = round(corner)
        val bounded = round.any { it.surface.hasBorder }
        return round.indices.mapNotNull { at ->
            stillWanted()
            val (three, rest) = peelAt(round, at)
            val hits = rest.asSequence()
                .map { tried { placed(corner, three, it) } }
                .takeWhile { it != null && it.first.distanceTo(corner.position) > tolerance.linear }
                .toList()
            if (hits.size == rest.size) {
                val own = hits.first()!!.first
                val past = if (bounded) peelBeyond(corner, three, rest, own) else 0.0
                val tip = edgesAt(corner).any { edge ->
                    val end = if (edge.startVertex === corner) edge.start else edge.end
                    facesOf.getValue(edge).all { it in three } && edge.curve.point(end).distanceTo(own) <= tolerance.linear
                }
                Peel(at, hits.all { it?.second == true }, past, stood(corner, three), tip)
            } else {
                stays(corner, three, rest)?.let { Peel(at, kept = false, past = 0.0, stood = false) }
            }
        }.sortedWith(
            compareBy<Peel> {
                if (it.past <=
                    tolerance.linear
                ) {
                    0.0
                } else {
                    it.past
                }
            }.thenByDescending { it.kept }.thenByDescending { it.stood }.thenByDescending { it.tip },
        ).map { it.at }
    }

    private fun peelBeyond(corner: Vertex, three: List<Face>, rest: List<Face>, own: Vec3): Double {
        val ownPast = three.maxOf { it.surface.beyond(own) }
        if (rest.size != 2) return ownPast
        val rem = listOf(three[0], three[2], rest[0], rest[1])
        val splitPast = listOf(0, 1).mapNotNull { i ->
            val a = rem[i]
            val b = rem[(i + 1) % SPLIT]
            val c = rem[(i + 2) % SPLIT]
            val d = rem[(i + 3) % SPLIT]
            val p1 = tried { placed(corner, listOf(a, b, c), d) }?.first ?: return@mapNotNull null
            val p2 = tried { placed(corner, listOf(c, d, a), b) }?.first ?: return@mapNotNull null
            if (p1.distanceTo(p2) <= tolerance.linear) return@mapNotNull null
            maxOf(
                listOf(a, b, c).maxOf { it.surface.beyond(p1) },
                listOf(c, d, a).maxOf { it.surface.beyond(p2) },
            )
        }.minOrNull() ?: Double.POSITIVE_INFINITY
        return maxOf(ownPast, splitPast)
    }

    /**
     * Where the corner left goes when [three] already meet where [corner] stands, as two fillets and the face both run
     * along do once the ball between them has closed: the [rest], with the faces either side of the middle one, meet
     * elsewhere, and it is they that leave. Null where [three] do not meet there or the rest do not meet apart from it.
     */
    private fun stays(corner: Vertex, three: List<Face>, rest: List<Face>): Vec3? {
        if (rest.size != SPLIT - 2) return null
        val here = tried { placed(corner, three, rest.first()) }?.first
        if (here == null || here.distanceTo(corner.position) > tolerance.linear) return null
        return tried { placed(corner, listOf(three[2], rest[0], rest[1]), three[0]) }?.first
            ?.takeIf { it.distanceTo(corner.position) > tolerance.linear }
    }

    private fun peelAt(round: List<Face>, at: Int): Pair<List<Face>, List<Face>> =
        round.indices.map { round[(at + it) % round.size] }.let { it.take(CORNER) to it.drop(CORNER) }

    private fun peel(corner: Vertex, round: List<Face>) {
        val (three, rest) = peelAt(round, peeled[corner] ?: 0)
        val (a, b, c) = three
        // Where the three already meet at the corner it is the rest that leave it, for where they meet ([stays]).
        val left = stays(corner, three, rest)
        val found = left ?: tried { placed(corner, three, rest.first()) }?.first ?: refuse(corner)
        val one = Vertex(found)
        edgesAt(corner).filter { (b in facesOf.getValue(it)) == (left == null) }.forEach { endsAt[it to corner] = one }
        val chord = found - corner.position
        val made = Edge(Line(corner.position, chord.normalized()), 0.0, chord.length, corner, one)
        between += made
        listOf(a, c).forEach { face ->
            val coming = face.loops.flatMap { it.coedges }.first { it.endVertex === corner }
            // Coming in beside B it arrives at the new corner, and the new edge takes it back to the one left; where
            // it is the rest that leave, the other way about.
            after[coming] = Coedge(made, (b !in facesOf.getValue(coming.edge)) == (left == null))
        }
    }

    private fun split(corner: Vertex) {
        val round = round(corner)
        if (round.size > SPLIT) return peel(corner, round)
        val tries = listOf(0, 1).map { i -> placings(listOf(i, i + 1, i + 2, i + 3).map { round[it % round.size] }, corner) }
        val ways = tries.mapNotNull { wayAcross(corner, it) }
        val way = ways.maxByOrNull { worth(corner, it) } ?: halfWay(corner, tries) ?: refuse(corner)
        val (a, b, c, d) = way.across
        val (one, other) = Vertex(way.one.first) to Vertex(way.other.first)
        // Each edge at the corner lies between two faces next to each other round it: those beside B go to the first
        // new corner, those beside D to the second.
        edgesAt(corner).forEach { edge -> endsAt[edge to corner] = if (b in facesOf.getValue(edge)) one else other }
        val made = way.seam?.let { seam -> along(seam, one, other) } ?: run {
            val chord = other.position - one.position
            Edge(Line(one.position, chord.normalized()), 0.0, chord.length, one, other)
        }
        // Between two pieces of one surface no meeting of surfaces is there to find: the edge is the line between its
        // corners, where that lies on the surface, as along a cone, or the seam it parts along ([parted]).
        if (!coincident(a, c, tolerance)) between += made
        listOf(a, c).forEach { face ->
            val loop = face.loops.single { loop -> loop.coedges.any { it.endVertex === corner } }.coedges
            val coming = loop.first { it.endVertex === corner }
            // Coming in beside D it arrives at the second corner, and the new edge takes it on to the first.
            val fromSecond = d in facesOf.getValue(coming.edge)
            after[coming] = Coedge(made, (made.startVertex === one) != fromSecond)
        }
    }

    /**
     * The way [corner] splits as [placings] place it, across its faces' first and third, its new corners where each
     * three of the four now meet; between two pieces of one surface, along the line between those where it lies on the
     * surface, or else along the seam they part on ([parted]). Null where either new corner is not found.
     */
    private fun wayAcross(corner: Vertex, placings: Placings): Way? {
        val (across, one, other) = placings
        val (a, _, c) = across
        val placed = if (one != null && other != null && one.first.distanceTo(other.first) > 0.0) Way(across, one, other) else null
        val middle = placed?.let { (it.one.first + it.other.first) * HALF }
        return when {
            !coincident(a, c, tolerance) -> placed
            middle != null && abs(a.surface.signedDistance(middle)) <= tolerance.linear -> placed
            else -> parted(corner, across)
        }
    }

    /**
     * Whether [way]'s new corners each lie on their own faces' side of the seams at [corner] between faces that meet
     * smoothly: where one corner has both faces of such a seam and the other only one of them, the other lies on that
     * one's side. Two pieces of one smooth surface, as two bands of a twisted bar's side, lie on each other's run-on
     * past their seam, and both ways may place their corners on the surfaces there; only one of them places the corner
     * on the piece that is there.
     */
    private fun sided(corner: Vertex, way: Way): Boolean {
        val (a, b, c, d) = way.across
        val (one, other) = way.one.first to way.other.first
        val ofOne = setOf(a, b, c)
        return listOf(a to b, b to c, c to d, d to a).all { (x, y) ->
            val seam = edgesAt(corner).singleOrNull { facesOf.getValue(it).containsAll(listOf(x, y)) }
            if (seam == null || !smoothAlong(seam, x, y, tolerance)) return@all true
            // The corner with both faces lies on the seam; the other has one of them, whose other edge at the corner
            // leaves into its side.
            val (onSeam, off, alone) = if (x in ofOne &&
                y in ofOne
            ) {
                Triple(one, other, if (x in setOf(c, d, a)) x else y)
            } else {
                Triple(other, one, if (x in ofOne) x else y)
            }
            val beside = edgesAt(corner).singleOrNull { it !== seam && alone in facesOf.getValue(it) } ?: return@all true
            val along = leavingAt(seam, corner)
            val normal = alone.normalAt(corner.position)
            val rawAcross = normal cross along
            val sign = rawAcross dot leavingAt(beside, corner)
            if (abs(sign) <= tolerance.angular) return@all true
            val across = if (sign < 0.0) -rawAcross else rawAcross
            ((off - onSeam) dot across) >= -tolerance.linear
        }
    }

    /**
     * How well [way] splits [corner], where both ways meet: first the way whose corners lie each on its own faces' side
     * of the smooth seams there, then the way that leaves every edge there running on as it ran ([onward]), then the
     * way whose corners the fourth faces keep.
     */
    private fun worth(corner: Vertex, way: Way): Int =
        listOf(sided(corner, way), onward(corner, way), way.one.second && way.other.second).fold(0) { worth, holds ->
            worth * 2 + if (holds) 1 else 0
        }

    /**
     * Whether [way] leaves each edge at [corner] running on towards its new corner the way it ran towards the corner,
     * from its other end: a way that takes a corner back past an edge's other end, as a plate's flank and its floor a
     * degree apart meeting the side wall the round between them came off, crossed far along their meeting by the
     * plate's round outside, closes that edge up where the other way leaves it as it ran. So does one that takes it to
     * the other end itself ([meetAt]).
     */
    private fun onward(corner: Vertex, way: Way): Boolean {
        val (a, b, c, d) = way.across
        return edgesAt(corner).all { edge ->
            if (edge.isClosed) return@all true
            val end = if (edge.startVertex === corner) edge.endVertex else edge.startVertex
            val far = end.position
            val (to, three) = if (b in facesOf.getValue(edge)) way.one.first to listOf(a, b, c) else way.other.first to listOf(c, d, a)
            ((to - far) dot (corner.position - far)) > 0.0 && !meetAt(facesAt, three, end, to, tolerance)
        }
    }

    /**
     * The way [corner] splits where one of its new corners is placed away from it and the three faces of the other
     * meet nowhere: those of a countersink's rim, the hole's wall, and the plate face the countersink ends on, once the
     * plate is made thicker, as the countersink, which stays, then ends within the hole. That corner stands where the
     * corner stood, and the edge between the two of its faces either side of the third is given up for the third face,
     * which comes through between them ([EdgeMerges]). Of two such ways, the one whose placed corner lies further off:
     * three faces that all stay meet where the corner stood, as loosely as a file held it. Null where no way places
     * exactly one new corner off the corner.
     */
    private fun halfWay(corner: Vertex, tries: List<Placings>): Way? = tries.mapNotNull { (across, one, other) ->
        val stood = corner.position to false
        when {
            coincident(across[0], across[2], tolerance) -> null
            one != null && other == null -> Way(across, one, stood) to one.first.distanceTo(corner.position)
            one == null && other != null -> Way(across, stood, other) to other.first.distanceTo(corner.position)
            else -> null
        }
    }.filter { it.second > tolerance.linear }.maxByOrNull { it.second }?.first

    /**
     * Where each three of [across] meet for a split across its first and third, the fourth's keeping told: null where they
     * do not. Two of the three that are pieces of one surface meet anywhere along it, and the steps towards where all
     * three meet settle anywhere along the third's crossing of it: the corner they share is on the seam between them, or
     * none. Two pieces of a disk's rounded edge, one under a pin and one round the rest, were met with the pin's wall
     * pushed in a few microns up the round past the rim it runs into, and the split went that way.
     */
    private fun placings(across: List<Face>, corner: Vertex): Placings {
        val (a, b, c, d) = across
        val onSeams = { three: List<Face>, at: Vec3 ->
            edgesAt(corner).all { edge ->
                val pair = facesOf.getValue(edge)
                val pieces = pair.size == 2 && three.containsAll(pair) && coincident(pair[0], pair[1], tolerance)
                !pieces || edge.curve.let { it.point(it.parameter(at)).distanceTo(at) } <= tolerance.linear
            }
        }
        // A search that runs off where nothing meets places no corner.
        val placing = { three: List<Face>, fourth: Face -> tried { placed(corner, three, fourth) }?.takeIf { onSeams(three, it.first) } }
        return Placings(across, placing(listOf(a, b, c), d), placing(listOf(c, d, a), b))
    }

    /**
     * The way [corner] splits across [across]'s first and third faces, two pieces of one surface, as a round's either
     * side of where a hole's wall comes to touch the wall the round runs from: moved off, the hole's wall crosses the
     * round below the corner, and the pieces join there. The seam between them is where the surface meets the plane
     * through the corner that parts the first piece's edges there from the third's ([squareAt]), and the new corners lie
     * where the second and the fourth face cross it. Null where no such seam is found, or either face does not cross it.
     */
    private fun parted(corner: Vertex, across: List<Face>): Way? {
        val (a, b, c, d) = across
        val seams = seams
        val square = squareAt(corner, across)
        if (seams == null || square == null) return null
        val seam = tried { seams.section(a, Plane(Frame.fromZ(corner.position, square)), corner.position) } ?: return null
        val one = tried { seams.crossing(seam, listOf(a, b, c), d, corner) }
        val other = tried { seams.crossing(seam, listOf(c, d, a), b, corner) }
        return if (one != null && other != null && one.first.distanceTo(other.first) > tolerance.linear) {
            Way(across, one, other, seam)
        } else {
            null
        }
    }

    /**
     * The way from the edges at [corner] of [across]'s first face to those of its third, along the first's surface
     * there, as a unit vector: the seam between the two runs square to it. Null where an edge is missing or the way is
     * none.
     */
    private fun squareAt(corner: Vertex, across: List<Face>): Vec3? {
        val (a, b, c, d) = across
        val sides = listOf(a to b, a to d, c to b, c to d).mapNotNull { (one, other) ->
            edgesAt(corner).singleOrNull { facesOf.getValue(it).containsAll(listOf(one, other)) }?.let { leavingAt(it, corner) }
        }
        if (sides.size != SPLIT) return null
        val normal = a.normalAt(corner.position)
        val towards = sides[2] + sides[3] - sides[0] - sides[1]
        return (towards - normal * (towards dot normal)).takeIf { it.length > tolerance.linear }?.normalized()
    }

    /** The edge along [seam] from [one] to [other], the short way round a closed one, running whichever way its parameter does. */
    private fun along(seam: Curve, one: Vertex, other: Vertex): Edge {
        var (from, to) = seam.parameter(one.position) to seam.parameter(other.position)
        seam.period?.let { period ->
            if (to - from > period / 2) from += period
            if (from - to > period / 2) to += period
        }
        return if (from <= to) Edge(seam, from, to, one, other) else Edge(seam, to, from, other, one)
    }

    /**
     * A split of a corner across the first and third of [across], its new corners [one] and [other], and the curve the
     * edge between them runs along, where that is no line.
     */
    private data class Placings(val across: List<Face>, val one: Pair<Vec3, Boolean>?, val other: Pair<Vec3, Boolean>?)

    private class Way(val across: List<Face>, val one: Pair<Vec3, Boolean>, val other: Pair<Vec3, Boolean>, val seam: Curve? = null)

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

    private fun edgesAt(corner: Vertex): List<Edge> = body.edgesEnding(corner)

    private fun refuse(corner: Vertex): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a corner whose faces' offsets no longer meet at one point could not be split in two",
        listOf(corner.position),
        facesAt.getValue(corner).map { it.name },
    )

    companion object {
        /** The faces at a corner that splits. */
        const val SPLIT = 4

        // Three surfaces can share a line even where one face ends before the far vertex.
        fun meetAt(facesAt: Map<Vertex, List<Face>>, three: List<Face>, end: Vertex, found: Vec3, tolerance: Tolerance): Boolean {
            if (!facesAt.getValue(end).containsAll(three)) return false
            val at = end.position
            return listOf(at, (at + found) * HALF).all { on -> three.all { abs(it.surface.signedDistance(on)) <= tolerance.linear } }
        }

        /** A maximal subset of [corners] with no two joined by an edge of [body]. */
        fun nonAdjacent(body: Body, corners: Collection<Vertex>): List<Vertex> = corners.fold(emptyList()) { chosen, corner ->
            val adjacent = body.edgesEnding(corner).any { edge ->
                val other = if (edge.startVertex === corner) edge.endVertex else edge.startVertex
                other in chosen
            }
            if (adjacent) chosen else chosen + corner
        }

        /**
         * [body] with one face taken off each corner of [corners] (none adjacent) to a corner of its own, and the
         * edges made, each way it may be ([peels]). [stood] says whether three of a corner's faces
         * had a corner of their own before others closed.
         */
        fun peeling(
            body: Body,
            corners: Collection<Vertex>,
            placed: (Vertex, List<Face>, Face) -> Pair<Vec3, Boolean>?,
            tolerance: Tolerance,
            stood: (Vertex, List<Face>) -> Boolean,
        ): List<() -> Pair<Body, Set<Edge>>> {
            val batch = nonAdjacent(body, corners)
            val splitter = CornerSplits(body, batch, placed, tolerance, stood = stood)
            val ranked = LinkedHashMap<Vertex, List<Int>>()
            batch.forEach { corner ->
                val ways = splitter.peels(corner)
                if (ways.isEmpty()) return emptyList()
                ranked[corner] = ways
            }
            if (batch.size == 1) {
                val corner = batch.single()
                return ranked.getValue(corner).map { at ->
                    { CornerSplits(body, batch, placed, tolerance, mapOf(corner to at)).let { it.result() to it.made } }
                }
            }
            val top = ranked.mapValues { it.value.first() }
            return listOf { CornerSplits(body, batch, placed, tolerance, top).let { it.result() to it.made } }
        }

        /** How many faces a corner has that splits a face at a time: a fillet's two sides and the three faces its end stood on. */
        const val PEELED = 5

        /** The faces at a corner taken off one that splits. */
        private const val CORNER = 3

        private const val HALF = 0.5
    }
}

/** The way [edge]'s curve leaves [corner], one of its ends, as a unit vector. */
internal fun leavingAt(edge: Edge, corner: Vertex): Vec3 =
    edge.curve.derivative(if (edge.startVertex === corner) edge.start else edge.end).normalized() *
        if (edge.startVertex === corner) 1.0 else -1.0

/** Where two pieces of one surface across a corner that splits part ([CornerSplits]), on the surfaces as moved. */
internal interface Seams {
    /** The curve [plane] cuts from [piece]'s moved surface, the one nearest [near]; null where none passes near. */
    fun section(piece: Face, plane: Plane, near: Vec3): Curve?

    /** Where the middle face of [three] crosses [seam] from [corner], on all three, and whether [fourth] keeps that point. */
    fun crossing(seam: Curve, three: List<Face>, fourth: Face, corner: Vertex): Pair<Vec3, Boolean>?
}
