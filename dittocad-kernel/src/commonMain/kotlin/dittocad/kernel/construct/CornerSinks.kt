package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/**
 * [body] with the column of a corner that a move sinks into a wall taken out, and the faces either side of the column
 * merged. A bar's corner poking out of a collar the bar is joined to stands between two pieces of the collar's wall and
 * two of its top, and ends in a nub on the face flush with the bar's end. A side of the bar moved in takes the corner
 * inside the collar along the collar's whole height: the nub closes, the strips of the bar's two sides beside the
 * corner leave the collar's height, the wall's two pieces become one wall and the top's two one top, and the corner
 * edge begins on the top.
 *
 * In [Column]'s names: the nub's two edges go for one between [Column.f] and the wall; the edges up the wall beside the
 * corner go; the corner edge begins where the top's surface crosses it; the top's edges along the bar's sides run on to
 * that point. A merged face takes the lower of the two names and answers to both, as faces a Boolean merges do. The
 * new corner stands where its faces meet unmoved, and the edges [made] lie on no settled curve yet: the next
 * [Resurfacing] places them on the moved surfaces, as it places every corner and edge of the body.
 */
internal class CornerSinks(private val body: Body, private val column: Column, private val tolerance: Tolerance) {
    /**
     * The wall's two pieces, at the far ends of [Column.e1] and [Column.e2], and the edges up their sides beside the
     * column from there, each side in as many edges as a file wrote it, each edge with the corner it goes up to.
     */
    internal class Wall(val pieces: Pair<Face, Face>, val ups: Pair<List<Pair<Edge, Vertex>>, List<Pair<Edge, Vertex>>>)

    /** The bar's corner edge, from the corner of the nub, and where the top's surface crosses it: the point and its parameter. */
    internal class Crossing(val corner: Edge, val at: Vec3, val t: Double)

    /**
     * A corner's column: the [turn] of a loop of [f] into the corner [v0] and out of it, both edges closed up by the
     * move; the bar's [sides] beside them; the [wall]'s pieces at their far ends, [v1] and [v2], and the edges up from
     * there to [v3] and [v4], where the [top]'s pieces are; and where the top crosses the bar's corner edge ([crossing]).
     */
    internal class Column(
        val f: Face,
        val turn: Pair<Coedge, Coedge>,
        val sides: Pair<Face, Face>,
        val wall: Wall,
        val top: Pair<Face, Face>,
        val crossing: Crossing,
    ) {
        val e1: Coedge get() = turn.first
        val e2: Coedge get() = turn.second
        val p: Face get() = sides.first
        val q: Face get() = sides.second
        val a: Face get() = wall.pieces.first
        val b: Face get() = wall.pieces.second
        val t1: Face get() = top.first
        val t2: Face get() = top.second
        val up1: List<Pair<Edge, Vertex>> get() = wall.ups.first
        val up2: List<Pair<Edge, Vertex>> get() = wall.ups.second
        val corner: Edge get() = crossing.corner
        val v0: Vertex get() = e1.endVertex
        val v1: Vertex get() = e1.startVertex
        val v2: Vertex get() = e2.endVertex
        val v3: Vertex get() = up1.last().second
        val v4: Vertex get() = up2.last().second
        val faces: List<Face> get() = listOf(f, p, q, a, b, t1, t2)
    }

    private val v5 = Vertex(column.crossing.at)

    private val facesOf = facesOfEdges(body)

    /** [edge]'s use in the loop of [face] that holds it, and that loop. */
    private fun useIn(face: Face, edge: Edge): Pair<Loop, Int> {
        val loop = face.loops.single { loop -> loop.coedges.any { it.edge === edge } }
        return loop to loop.coedges.indexOfFirst { it.edge === edge }
    }

    /** The edge at [vertex] between [one] and [other]. */
    private fun between(vertex: Vertex, one: Face, other: Face): Edge =
        body.edges.single { (it.startVertex === vertex || it.endVertex === vertex) && facesOf.getValue(it).toSet() == setOf(one, other) }

    private val fA = between(column.v1, column.f, column.a)
    private val tA = between(column.v3, column.t1, column.a)
    private val alongP = between(column.v3, column.t1, column.p)
    private val alongQ = between(column.v4, column.t2, column.q)

    private val n1 = continued(fA, column.v1, column.v2)
    private val n2 = continued(tA, column.v3, column.v4)
    private val cornerOn = startingAt(column.corner, column.v0, column.crossing.t)
    private val alongPOn = runOn(alongP, column.v3, v5)
    private val alongQOn = runOn(alongQ, column.v4, v5)

    /** The corners left between two edges of one curve each: where the wall's two pieces met F and the top. */
    val ended: Set<Vertex> get() = with(column) { setOf(v1, v2, v3, v4) }

    /** The edges made: between F and the wall, between the wall and the top, the corner edge from the top up, and the top's sides along the bar run on. */
    val made: Set<Edge> get() = setOf(n1, n2, cornerOn, alongPOn, alongQOn)

    fun result(): Body = with(column) {
        val from = { edge: Edge, vertex: Vertex -> Coedge(edge, edge.startVertex === vertex) }
        val into = { edge: Edge, vertex: Vertex -> Coedge(edge, edge.endVertex === vertex) }
        // F: into v1, e1, e2, out of v2 becomes into v1, the wall's foot to v2, out of v2.
        val newF = spliced(f, e1.edge, 2, listOf(from(n1, v1)))
        // P: the corner into v0, e1 back to v1, up to v3, along the top: the corner into v5, along the top from v5.
        val newP = spliced(p, column.corner, up1.size + 3, listOf(into(cornerOn, v5), from(alongPOn, v5)))
        // Q: along the top into v4, down to v2, e2 back to v0, the corner up: along the top into v5, the corner from v5.
        val newQ = spliced(q, alongQ, up2.size + 3, listOf(into(alongQOn, v5), from(cornerOn, v5)))
        // The wall: A round from v1 to v3, across to v4, B round from v4 to v2, across back to v1.
        val wall =
            within(a, up1.first().first, up1.last().first) + from(n2, v3) + within(b, up2.last().first, up2.first().first) + from(n1, v2)
        // The top: T1 round from v3 to its side along P, run on to v5, back along Q's side to T2, round to v4, across to v3.
        val top = after(t1, alongP) + into(alongPOn, v5) + from(alongQOn, v5) + after(t2, alongQ) + from(n2, v4)
        val wallFace = merged(a, b, Loop(wall), up1.first().first, up2.first().first)
        val topFace = merged(t1, t2, Loop(top), alongP, alongQ)
        val changed = mapOf(f to newF, p to newP, q to newQ)
        Body(
            body.faces.mapNotNull { face ->
                when (face) {
                    a -> wallFace
                    t1 -> topFace
                    b, t2 -> null
                    else -> changed[face] ?: face
                }
            },
        )
    }

    /** [face] with [count] uses in a row, from the use of [first], taken out of its loop and [put] in their place. */
    private fun spliced(face: Face, first: Edge, count: Int, put: List<Coedge>): Face {
        val (loop, index) = useIn(face, first)
        val size = loop.coedges.size
        val kept = (count until size).map { loop.coedges[(index + it) % size] }
        val changed = Loop(put + kept)
        return face.withLoops(face.loops.map { if (it === loop) changed else it })
    }

    /** The uses of [face]'s loop that holds [first] and [last] after [first] round to before [last]. */
    private fun within(face: Face, first: Edge, last: Edge): List<Coedge> {
        val (loop, index) = useIn(face, first)
        val size = loop.coedges.size
        return (1 until size).map { loop.coedges[(index + it) % size] }.takeWhile { it.edge !== last }
    }

    /** The uses of [face]'s loop that holds [edge] after it round to before it. */
    private fun after(face: Face, edge: Edge): List<Coedge> {
        val (loop, index) = useIn(face, edge)
        val size = loop.coedges.size
        return (1 until size).map { loop.coedges[(index + it) % size] }
    }

    /** [first] and [second] made one under the lower name, answering to both: bounded by [outer], and every loop of either but those holding [firstEdge] and [secondEdge]. */
    private fun merged(first: Face, second: Face, outer: Loop, firstEdge: Edge, secondEdge: Edge): Face {
        val named = minOf(first, second, compareBy { it.name })
        val rest =
            first.loops.filterNot { it === useIn(first, firstEdge).first } +
                second.loops.filterNot { it === useIn(second, secondEdge).first }
        return Face(named.surface, named.forward, listOf(outer) + rest, named.name, first.origins + second.origins)
    }

    /**
     * An edge on [edge]'s curve going on from its end [at] to [to], where the curve reaches [to]: a wall's foot or top
     * on past where the corner stood. A line between the two where it does not, until a [Resurfacing] finds the curve.
     */
    private fun continued(edge: Edge, at: Vertex, to: Vertex): Edge {
        val curve = edge.curve
        val period = curve.period
        val raw = curve.parameter(to.position)
        val onward = edge.endVertex === at
        val t = when {
            period == null -> raw
            onward -> edge.end + wrapped(raw - edge.end, 0.0, period)
            else -> edge.start - wrapped(edge.start - raw, 0.0, period)
        }
        val reaches = curve.point(t).distanceTo(to.position) <= tolerance.linear && if (onward) t > edge.end else t < edge.start
        return when {
            reaches && onward -> Edge(curve, edge.end, t, at, to)
            reaches -> Edge(curve, t, edge.start, to, at)
            else -> straight(at, to)
        }
    }

    /** [edge] with its end [at] taken on to [to] along its curve where the curve reaches it, else spanned as it was. */
    private fun runOn(edge: Edge, at: Vertex, to: Vertex): Edge {
        val raw = edge.curve.parameter(to.position)
        val reaches = edge.curve.point(raw).distanceTo(to.position) <= tolerance.linear && edge.curve.period == null
        return if (edge.endVertex === at) {
            Edge(edge.curve, edge.start, if (reaches && raw > edge.start) raw else edge.end, edge.startVertex, to)
        } else {
            Edge(edge.curve, if (reaches && raw < edge.end) raw else edge.start, edge.end, to, edge.endVertex)
        }
    }

    /** [edge] with its end [from] taken to [v5], at parameter [t] of its curve. */
    private fun startingAt(edge: Edge, from: Vertex, t: Double): Edge = with(edge) {
        if (startVertex === from) Edge(curve, t, end, v5, endVertex) else Edge(curve, start, t, startVertex, v5)
    }

    private fun straight(from: Vertex, to: Vertex): Edge {
        val chord = to.position - from.position
        return Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
    }

    /**
     * Finds the column of a corner a move sinks into a wall, as [CornerSinks] takes it: a loop turns at the corner
     * between two edges the move has [turned], each of whose far ends holds a piece of a wall, the two pieces on one
     * surface, as are the pieces of the top the wall's sides beside the corner run up to.
     */
    internal class Finder(
        private val facesOf: Map<Edge, List<Face>>,
        private val facesAt: Map<Vertex, List<Face>>,
        private val edgesAt: Map<Vertex, List<Edge>>,
        private val tolerance: Tolerance,
        private val turned: (Edge) -> Boolean,
    ) {
        /** The first such column of [body]; null where there is none. */
        fun find(body: Body): Column? = body.faces.asSequence().flatMap { face ->
            face.loops.asSequence().flatMap { loop ->
                loop.coedges.asSequence().zip((loop.coedges.drop(1) + loop.coedges.take(1)).asSequence())
            }
                .filter { (into, out) -> into.edge !== out.edge && turned(into.edge) && turned(out.edge) }
                .map { (into, out) -> Triple(face, into, out) }
        }.firstNotNullOfOrNull { (face, into, out) -> columnAt(face, into, out) }

        private fun plain(vertex: Vertex): Boolean = facesAt.getValue(vertex).size == CORNER && edgesAt.getValue(vertex).size == CORNER

        private fun third(vertex: Vertex, one: Face, other: Face): Face? =
            facesAt.getValue(vertex).filterNot { it === one || it === other }.singleOrNull()

        private fun between(vertex: Vertex, one: Face, other: Face): Edge? =
            edgesAt.getValue(vertex).singleOrNull { facesOf.getValue(it).toSet() == setOf(one, other) }

        private fun across(edge: Edge, face: Face): Face? = facesOf.getValue(edge).takeIf { it.size == 2 }?.singleOrNull { it !== face }

        private fun columnAt(f: Face, e1: Coedge, e2: Coedge): Column? {
            val ends = listOf(e1.endVertex, e1.startVertex, e2.endVertex)
            if (ends.toSet().size != ends.size || !ends.all(::plain)) return null
            val sides = across(e1.edge, f)?.let { p -> across(e2.edge, f)?.let { q -> p to q } }
            val wall = sides?.let { wallOf(f, e1, e2, it) }
            val top = wall?.let { topOf(checkNotNull(sides), it) }
            val corner = edgesAt.getValue(e1.endVertex).singleOrNull { it !== e1.edge && it !== e2.edge }
            val crossing = top?.let { corner?.let { crossing(it, e1.endVertex, top.first) } }
            return crossing?.let { Column(f, e1 to e2, checkNotNull(sides), checkNotNull(wall), checkNotNull(top), it) }?.takeIf(::stands)
        }

        private fun wallOf(f: Face, e1: Coedge, e2: Coedge, sides: Pair<Face, Face>): Wall? {
            val (v1, v2) = e1.startVertex to e2.endVertex
            val pieces = third(v1, f, sides.first)?.let { a -> third(v2, f, sides.second)?.let { b -> a to b } } ?: return null
            val ups = upFrom(v1, sides.first, pieces.first)?.let { up1 -> upFrom(v2, sides.second, pieces.second)?.let { up1 to it } }
            return ups?.let { Wall(pieces, it) }
        }

        /**
         * The edges between [side] and [wall] from [foot] on, through corners of those two faces alone, to the first
         * corner of three faces, each with the corner it goes to; null where they do not reach one or close on themselves.
         */
        private fun upFrom(foot: Vertex, side: Face, wall: Face): List<Pair<Edge, Vertex>>? {
            val pair = setOf(side, wall)
            val along = { at: Vertex, from: Edge? ->
                edgesAt.getValue(at).filterNot { it === from }.singleOrNull {
                    facesOf.getValue(it).toSet() ==
                        pair
                }
            }
            val through = { at: Vertex -> at !== foot && facesAt.getValue(at).toSet() == pair && edgesAt.getValue(at).size == 2 }
            val steps = generateSequence(along(foot, null)?.let { it to other(it, foot) }) { (edge, at) ->
                along(at, edge)?.takeIf { through(at) }?.let { it to other(it, at) }
            }.take(edgesAt.size).toList()
            val top = steps.lastOrNull()?.second
            return steps.takeIf { top != null && top !== foot && steps.none { it.first.isClosed } && plain(top) }
        }

        /** [up], the edges from [foot] up a side, the other way: each from the corner above it down to the one below. */
        private fun down(up: List<Pair<Edge, Vertex>>, foot: Vertex): List<Pair<Edge, Vertex>> =
            up.mapIndexed { i, (edge, _) -> edge to (if (i == 0) foot else up[i - 1].second) }.reversed()

        /** The top's pieces at the upper ends of the wall's sides. */
        private fun topOf(sides: Pair<Face, Face>, wall: Wall): Pair<Face, Face>? {
            val (v3, v4) = wall.ups.first.last().second to wall.ups.second.last().second
            return third(v3, sides.first, wall.pieces.first)?.let { t1 -> third(v4, sides.second, wall.pieces.second)?.let { t1 to it } }
        }

        /** Whether the faces round [column] stand as [CornerSinks] takes them, each loop running round it the one way. */
        private fun stands(column: Column): Boolean = with(column) {
            val corners = listOf(v0, v1, v2, v3, v4)
            val far = other(corner, v0)
            val apart = corners.toSet().size == corners.size && far !== v3 && far !== v4 && !corner.isClosed
            apart && plain(v3) && plain(v4) && faces.toSet().size == faces.size && alike(a, b) && alike(t1, t2) &&
                runs(p, listOf(corner to v0, e1.edge to v1) + up1) && runs(q, down(up2, v2) + listOf(e2.edge to v0, corner to null))
        }

        /** Whether [a] and [b] lie on one surface facing one way, as two pieces of a wall a corner parts. */
        private fun alike(a: Face, b: Face): Boolean {
            val at = a.edges.first().midpoint
            return coincident(a, b, tolerance) && (a.normalAt(at) dot b.normalAt(at)) > 0.0
        }

        /** Where [top]'s surface crosses [corner] nearest its end [from]; null where it does not. */
        private fun crossing(corner: Edge, from: Vertex, top: Face): Crossing? {
            val forward = corner.startVertex === from
            val span = corner.end - corner.start
            val parameter = { s: Double -> if (forward) corner.start + span * s else corner.end - span * s }
            val off = { s: Double -> top.surface.signedDistance(corner.curve.point(parameter(s))) }
            val samples = (0..SAMPLES).map { it.toDouble() / SAMPLES }
            val bracket = samples.zipWithNext().firstOrNull { (low, high) -> off(low) * off(high) <= 0.0 } ?: return null
            val s = (0 until HALVINGS).fold(bracket) { (low, high), _ ->
                val middle = (low + high) / 2
                if (off(low) * off(middle) <= 0.0) low to middle else middle to high
            }.let { (low, high) -> (low + high) / 2 }
            val within = s > 0.0 && s < 1.0 && abs(off(s)) <= tolerance.linear
            return Crossing(corner, corner.curve.point(parameter(s)), parameter(s)).takeIf { within }
        }
    }

    private companion object {
        /** Whether [face]'s loop uses [steps] in a row, each ending at its vertex where one is given. */
        fun runs(face: Face, steps: List<Pair<Edge, Vertex?>>): Boolean {
            val loop = face.loops.singleOrNull { loop -> loop.coedges.any { it.edge === steps.first().first } }?.coedges ?: return false
            val index = loop.indexOfFirst { it.edge === steps.first().first }
            return steps.withIndex().all { (i, step) ->
                val use = loop[(index + i) % loop.size]
                use.edge === step.first && (step.second == null || use.endVertex === step.second)
            }
        }

        fun other(edge: Edge, end: Vertex): Vertex = if (edge.startVertex === end) edge.endVertex else edge.startVertex

        const val CORNER = 3
        const val SAMPLES = 64
        const val HALVINGS = 60
    }
}
