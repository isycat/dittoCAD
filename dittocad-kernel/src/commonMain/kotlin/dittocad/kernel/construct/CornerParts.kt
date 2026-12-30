package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.boolean.disambiguated
import dittocad.kernel.boolean.pieceName
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.CurveStretch
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.boxOver
import dittocad.kernel.geometry.level
import dittocad.kernel.geometry.levelsAlong
import dittocad.kernel.geometry.mayMeet
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * [body] with the column of a corner that a move takes out through a wall: the reverse of [CornerSinks]. A corner of a
 * bar's two sides on the top of a collar the bar is joined to, moved out past the collar's wall, takes the wall's whole
 * height with it: the corner edge runs down to the face at the wall's foot and ends there in a nub; each side gains a
 * strip up the wall beside the corner; the wall is parted along the two strips and the top at the corner, each into two
 * faces, or, where it went round the bar, into one face whose two loops become one.
 *
 * A face parted in two is named as a Boolean names the pieces of a face it splits, after the faces that part each piece
 * from the rest ([pieceName]). Where the face is pieces merged before ([CornerSinks]), a piece whose name it answers to
 * takes that name back, and the piece that takes none keeps the rest, under the lowest. The new corners stand where
 * their faces meet once moved, and the edges [made] lie on no settled curve yet: the next [Resurfacing] places them.
 */
internal class CornerParts(private val body: Body, private val column: Column, private val tolerance: Tolerance) {
    /**
     * Where a corner comes out: [p] and [q], the bar's sides, meet [t], the top, at [v5], up from which runs [corner];
     * [m], the wall, meets the top along [top] and [f], the face at its foot, along [foot]. [at] holds where the new
     * corners stand.
     */
    internal class Column(
        val v5: Vertex,
        val sides: Pair<Face, Face>,
        val wall: Pair<Face, Face>,
        val t: Face,
        val edges: Edges,
        val at: Corners,
    ) {
        val p: Face get() = sides.first
        val q: Face get() = sides.second
        val m: Face get() = wall.first
        val f: Face get() = wall.second
        val faces: List<Face> get() = listOf(p, q, t, m, f)
    }

    /** The edges at the corner: up the bar between its sides, along the top beside each side, and the wall's along the top and the foot. */
    internal class Edges(val corner: Edge, val alongP: Edge, val alongQ: Edge, val top: Edge, val foot: Edge)

    /** Where the sides cross an edge of the wall's: [atP] and [atQ], at parameters [along] of the edge's curve. */
    internal class Crossings(val atP: Vec3, val atQ: Vec3, val along: Pair<Double, Double>)

    /** The new corners: [v0] where the sides meet the foot face, and where they cross the wall's [foot] and [top] edges. */
    internal class Corners(val v0: Vec3, val foot: Crossings, val top: Crossings)

    private val v0 = Vertex(column.at.v0)
    private val v1 = Vertex(column.at.foot.atP)
    private val v2 = Vertex(column.at.foot.atQ)
    private val v3 = Vertex(column.at.top.atP)
    private val v4 = Vertex(column.at.top.atQ)

    private val e = column.edges

    /** The foot's and the top's edge each in two, the span between the strips taken out: by the edge, its pieces from start to end. */
    private val footPieces = pieces(e.foot, column.at.foot.along, v1, v2)
    private val topPieces = pieces(e.top, column.at.top.along, v3, v4)

    private val nubP = straightEdge(v1, v0)
    private val nubQ = straightEdge(v0, v2)
    private val upP = straightEdge(v1, v3)
    private val upQ = straightEdge(v2, v4)
    private val alongP = shortened(e.alongP, column.v5, v3)
    private val alongQ = shortened(e.alongQ, column.v5, v4)
    private val corner = shortened(e.corner, column.v5, v0)

    /** The corners left between two edges of one curve: where the foot's or the top's edge, closed on itself, began and ended. */
    val ended: Set<Vertex> get() = listOf(e.foot, e.top).filter { it.isClosed }.map { it.startVertex }.toSet()

    /** The edges made: the nub's, up the strips, the corner edge down to the foot, and the top's along the sides cut back to the wall. */
    val made: Set<Edge> get() = setOf(nubP, nubQ, upP, upQ, alongP, alongQ, corner)

    /** The body with the column put back; null where a face it parts holds a loop the column does not touch, which no piece is known to take. */
    fun result(): Body? {
        val replaced = mapOf(
            e.foot to footPieces,
            e.top to topPieces,
            e.alongP to listOf(alongP),
            e.alongQ to listOf(alongQ),
            e.corner to listOf(corner),
        )
        val added = mapOf(
            column.f to listOf(nubP, nubQ),
            column.p to listOf(upP, nubP),
            column.q to listOf(upQ, nubQ),
            column.m to listOf(upP, upQ),
        )
        val rebuilt = body.faces.map { face -> rebuilt(face, replaced, added[face].orEmpty()) ?: return null }
        return Body(rebuilt.flatten())
    }

    /** [face] with [replaced] edges taken for their pieces and [added] ones joined in: one face, or two where its loop parts. */
    private fun rebuilt(face: Face, replaced: Map<Edge, List<Edge>>, added: List<Edge>): List<Face>? {
        if (face.edges.none { it in replaced } && added.isEmpty()) return listOf(face)
        val uses = face.loops.flatMap { loop ->
            loop.coedges.flatMap { use ->
                replaced[use.edge]?.let { usesOf(it, use.forward) }
                    ?: listOf(use)
            }
        }
        val loops = chainedLoops(uses, added) ?: return null
        // A loop parted in two parts the face, but for one going round it, whose two loops become one.
        return when (loops.size - face.loops.size) {
            0, -1 -> listOf(Face(face.surface, face.forward, loops, face.name, face.origins))
            1 -> if (face.loops.size == 1) parted(face, loops) else null
            else -> null
        }
    }

    /** [edges], an edge's pieces from its start to its end, used the way the edge was. */
    private fun usesOf(edges: List<Edge>, forward: Boolean): List<Coedge> =
        if (forward) edges.map { Coedge(it, true) } else edges.reversed().map { Coedge(it, false) }

    /**
     * [face] parted into a face for each of [loops], named as a Boolean names a face's pieces after the faces that part
     * each from the rest ([cutting]), from the name the face was given before a Boolean parted it, if one did. A piece
     * whose name [face] answers to, as a face pieces were merged into does, takes it back.
     */
    private fun parted(face: Face, loops: List<Loop>): List<Face> {
        val bounding = loops.map { loop -> cutting(face, loop.coedges.map { it.edge }) }
        val bases = face.origins.toList()
        val back = bounding.map { cutters -> bases.map { pieceName(it, cutters) }.firstOrNull { it in face.origins } }
        val claimed = back.filterNotNull().toSet()
        val piece = { i: Int, name: FaceName, origins: Set<FaceName> -> Face(face.surface, face.forward, listOf(loops[i]), name, origins) }
        if (claimed.isEmpty()) {
            val whole = cutting(face, face.edges)
            val base = bases.firstOrNull { pieceName(it, whole) == face.name } ?: face.name
            return disambiguated(loops.indices.map { i -> pieceName(base, bounding[i]).let { piece(i, it, face.origins + it) } })
        }
        val usedBases = bases.filter { base -> bounding.any { pieceName(base, it) in claimed } }.toSet()
        val rest = face.origins - claimed
        return loops.indices.map { i ->
            back[i]?.let { piece(i, it, usedBases + it) } ?: piece(i, (rest - usedBases).minOrNull() ?: face.name, rest)
        }
    }

    /** The names of the faces across [edges] of [face] that part it, as a Boolean's cutters do: all but those at the column's wall, foot and top. */
    private fun cutting(face: Face, edges: List<Edge>): List<FaceName> {
        val own = listOf(face, column.t, column.f, column.m)
        return edges.flatMap { edge -> across[edge] ?: sides[edge].orEmpty() }.distinct()
            .filterNot { other -> own.any { it === other || coincident(other, it, tolerance) } }
            .map { it.name }
    }

    private val across by lazy { facesOfEdges(body) }

    /** The bar's side each new edge along or up it runs beside, by edge: edges no face of the body holds yet. */
    private val sides: Map<Edge, List<Face>> by lazy {
        mapOf(upP to listOf(column.p), upQ to listOf(column.q), alongP to listOf(column.p), alongQ to listOf(column.q))
    }

    /** [edge] in two pieces, from its start to the nearer of [at] and from the farther to its end; the corners at those, [one] and [other], by which is nearer. */
    private fun pieces(edge: Edge, at: Pair<Double, Double>, one: Vertex, other: Vertex): List<Edge> {
        val (near, far) = if (at.first < at.second) (at.first to one) to (at.second to other) else (at.second to other) to (at.first to one)
        return listOf(
            Edge(edge.curve, edge.start, near.first, edge.startVertex, near.second),
            Edge(edge.curve, far.first, edge.end, far.second, edge.endVertex),
        )
    }

    /** [edge] with its end [from] taken to [to], on its curve where the curve reaches it, else straight. */
    private fun shortened(edge: Edge, from: Vertex, to: Vertex): Edge {
        val kept = if (edge.startVertex === from) edge.endVertex else edge.startVertex
        val onward = edge.endVertex === from
        val curve = edge.curve
        val t = curve.parameter(to.position)
        val reaches = curve.period == null && curve.point(t).distanceTo(to.position) <= tolerance.linear &&
            if (onward) t > edge.start else t < edge.end
        return when {
            reaches && onward -> Edge(curve, edge.start, t, kept, to)
            reaches -> Edge(curve, t, edge.end, to, kept)
            onward -> straightEdge(kept, to)
            else -> straightEdge(to, kept)
        }
    }

    /**
     * Finds a corner a move takes out through a wall, as [CornerParts] puts its column back: a corner of three faces, the
     * top among them staying, whose moved place lies outside the surface of a wall the top meets, where it did not, and
     * whose two other faces, moved, cross the top's edge along that wall and the wall's edge at its foot.
     */
    internal class Finder(
        private val facesOf: Map<Edge, List<Face>>,
        private val facesAt: Map<Vertex, List<Face>>,
        private val edgesAt: Map<Vertex, List<Edge>>,
        private val moved: Moved,
        private val tolerance: Tolerance,
    ) {
        /** What the move does: each face's surface, whether a face stays, where a corner goes, and where surfaces meet near a point (null where they do not). */
        internal class Moved(
            val surfaceOf: (Face) -> Surface,
            val stays: (Face) -> Boolean,
            val cornerOf: (Vertex) -> Vec3,
            val meeting: (List<Surface>, Vec3) -> Vec3?,
        )

        /** The first such corner of [body]; null where there is none. */
        fun find(body: Body): Column? = find(body.vertices)

        fun find(vertices: Collection<Vertex>): Column? = vertices.asSequence().filter {
            facesAt.getValue(it).size == CORNER &&
                edgesAt.getValue(it).size == CORNER
        }.firstNotNullOfOrNull(::columnAt)

        private fun columnAt(v5: Vertex): Column? {
            if (moved.cornerOf(v5).distanceTo(v5.position) <= tolerance.linear) return null
            return facesAt.getValue(v5).asSequence().filter(moved.stays).mapNotNull { t -> startOf(v5, t) }.flatMap { start ->
                start.t.edges.asSequence().mapNotNull { top -> across(top, start.t)?.let { Triple(start, top, it) } }
                    .filter { (_, top, m) -> top !in edgesAt.getValue(v5) && start.beside(m) }
            }.firstNotNullOfOrNull { (start, top, m) -> columnOf(start, top, m) }
        }

        /** The corner [v5] on top [t]: the bar's corner edge up from it between two sides, one moving at least, and the top's edges beside each. */
        private fun startOf(v5: Vertex, t: Face): Start? {
            val corner = edgesAt.getValue(v5).singleOrNull { t !in facesOf.getValue(it) }?.takeUnless { it.isClosed }
            // The bar grows where the corner comes out: each side that moves goes out past where it was.
            val out = moved.cornerOf(v5)
            val sides = corner?.let { facesOf.getValue(it) }
                ?.takeIf { both -> both.size == 2 && !both.all(moved.stays) && both.all { moved.stays(it) || outside(it, out) } }
                ?.let { it[0] to it[1] }
            val along = { side: Face -> edgesAt.getValue(v5).singleOrNull { facesOf.getValue(it).toSet() == setOf(side, t) } }
            return sides?.let { (p, q) ->
                along(p)?.let { ap -> along(q)?.let { aq -> Start(v5, sides, t, checkNotNull(corner), ap to aq) } }
            }
        }

        /** A corner of the bar on the top, as [startOf] finds it. */
        private inner class Start(val v5: Vertex, val sides: Pair<Face, Face>, val t: Face, val corner: Edge, val along: Pair<Edge, Edge>) {
            /** Whether [m] may be a wall the corner comes out through: it stays, and is not one of the corner's sides. */
            fun beside(m: Face): Boolean = moved.stays(m) && m !== sides.first && m !== sides.second

            private val at: Vec3 get() = moved.cornerOf(v5)

            /** The far ends, moved, of the corner edge and of the top's edges along the sides. */
            val ends: List<Vec3> get() = listOf(corner, along.first, along.second).map { moved.cornerOf(other(it, v5)) }

            /** Whether the sides' crossings of [top], at [crossed], lie on the top's edges along them once moved: those edges cross it. */
            fun crossedAlong(top: Edge, crossed: Pair<Double, Double>): Boolean =
                within(top.curve.point(crossed.first), ends[1]) && within(top.curve.point(crossed.second), ends[2])

            /** Whether [v0] lies past the moved corner from the corner edge's far end: the edge runs on down to it. */
            fun below(v0: Vec3): Boolean = ((v0 - at) dot (ends[0] - at)) < 0.0

            /** Whether [point] lies between the moved corner and [far], along the chord between them. */
            private fun within(point: Vec3, far: Vec3): Boolean {
                val chord = far - at
                val s = ((point - at) dot chord) / (chord dot chord)
                return s > 0.0 && s < 1.0
            }

            /** Whether the corner, moved, comes out through [m]'s surface. */
            fun walledBy(m: Face): Boolean = pokesThrough(m, v5.position, moved.cornerOf(v5))
        }

        /**
         * Whether the corner at [from], moved to [to], comes out through [wall]'s surface: never where no piece of the
         * surface comes near the way between, which no point of it is read to say.
         */
        private fun pokesThrough(wall: Face, from: Vec3, to: Vec3): Boolean =
            wall.surface.mayMeet(Aabb.of(listOf(from, to)), tolerance.linear) &&
                (out(wall, to) ?: 0.0) > tolerance.linear && (out(wall, from) ?: Double.POSITIVE_INFINITY) <= tolerance.linear

        /** Whether [at] lies outside [face]'s surface. */
        private fun outside(face: Face, at: Vec3): Boolean = (out(face, at) ?: 0.0) > tolerance.linear

        /** How far [at] lies outside [from]'s surface, along its outward normal; null where the surface has no normal there. */
        private fun out(from: Face, at: Vec3): Double? =
            outcomeOf { from.surface.signedDistance(at) * if (from.forward) 1.0 else -1.0 }.orNull()

        /** Whether no two of [points] stand together. */
        private fun apart(points: List<Vec3>): Boolean =
            points.withIndex().all { (i, a) -> points.drop(i + 1).all { b -> a.distanceTo(b) > tolerance.linear } }

        private fun other(edge: Edge, end: Vertex): Vertex = if (edge.startVertex === end) edge.endVertex else edge.startVertex

        private fun across(edge: Edge, face: Face): Face? = facesOf.getValue(edge).takeIf { it.size == 2 }?.singleOrNull { it !== face }

        /** The column at [start] with the wall [m] along [top]: its foot found, and where its new corners stand. */
        private fun columnOf(start: Start, top: Edge, m: Face): Column? {
            val (p, q) = start.sides
            // Whether the corner comes out through the wall is read first, at two points; the sides' crossings of the
            // top's edge, read along it, only then: a face the corner comes nowhere near is not asked of.
            val atTop = start.takeIf { it.walledBy(m) }?.let { along(it, top) }?.takeIf { start.crossedAlong(top, it) }
                ?.let { crossings(start, top, m, start.t, it) } ?: return null
            val (foot, f, atFoot) = m.edges.asSequence().filter { it !== top }.firstNotNullOfOrNull { foot ->
                across(foot, m)?.takeIf { it !== start.t && it !== p && it !== q && moved.stays(it) }
                    ?.let { f -> along(start, foot)?.let { crossings(start, foot, m, f, it) }?.let { Triple(foot, f, it) } }
            } ?: return null
            val edges = Edges(start.corner, start.along.first, start.along.second, top, foot)
            return moved.meeting(listOf(p, q, f).map(moved.surfaceOf), (atFoot.atP + atFoot.atQ) / 2.0)
                ?.takeIf { v0 -> start.below(v0) && apart(listOf(v0, atFoot.atP, atFoot.atQ, atTop.atP, atTop.atQ) + start.ends) }
                ?.let { v0 -> Column(start.v5, start.sides, m to f, start.t, edges, Corners(v0, atFoot, atTop)) }
        }

        /** Where [edge] crosses [face]'s moved surface ([crossingsAlong]), null where that fails: each pair asked once a search. */
        private fun crossingsOf(edge: Edge, face: Face): List<Double>? = crossings.getOrPut(edge to face) {
            outcomeOf { crossingsAlong(edge, moved.surfaceOf(face), tolerance) }.orNull()
        }

        private val crossings = LinkedHashMap<Pair<Edge, Face>, List<Double>?>()

        /** Where [start]'s sides, moved, cross [edge], each the crossing nearest the corner moved; null where either misses it. */
        private fun along(start: Start, edge: Edge): Pair<Double, Double>? {
            val near = moved.cornerOf(start.v5)
            val nearest = { face: Face -> crossingsOf(edge, face)?.minByOrNull { edge.curve.point(it).distanceTo(near) } }
            val (p, q) = start.sides
            return nearest(p)?.let { atP -> nearest(q)?.let { atQ -> (atP to atQ).takeIf { atP != atQ } } }
        }

        /** The corners [start]'s sides make with [m] and [other], between which [edge] runs, where they cross it [at]; null where either makes none. */
        private fun crossings(start: Start, edge: Edge, m: Face, other: Face, at: Pair<Double, Double>): Crossings? {
            val meet = { face: Face, t: Double -> moved.meeting(listOf(face, m, other).map(moved.surfaceOf), edge.curve.point(t)) }
            val (p, q) = start.sides
            return meet(p, at.first)?.let { atP -> meet(q, at.second)?.let { atQ -> Crossings(atP, atQ, at) } }
        }
    }

    private companion object {
        const val CORNER = 3
    }
}

/**
 * The parameters strictly within [edge]'s span where its curve crosses [surface]: each change of side along the span,
 * read at [CROSSING_SAMPLES] points and narrowed ([narrowed]), each point read once for the surface and its offsets
 * alike ([levelsAlong]). A stretch between two samples whose box lies clear of the surface's pieces holds no crossing
 * and neither end is read for it; none at all where the edge's bounds lie clear of them. A point far off a B-spline is
 * the dearest to tell the side of, and a face walked to its distance asks it of every edge again at each distance tried.
 */
internal fun crossingsAlong(edge: Edge, surface: Surface, tolerance: Tolerance): List<Double> {
    if (!surface.mayMeet(edge.bounds, tolerance.linear)) return emptyList()
    val along = CurveStretch(edge.curve, edge.start, edge.end, CROSSING_SAMPLES)
    val sampled = surface.levelsAlong(along)
    fun off(t: Double) = surface.level(edge.curve.point(t))
    val found = ArrayList<Double>(0)
    for (index in 1..CROSSING_SAMPLES) {
        val (from, to) = along.parameter(index - 1) to along.parameter(index)
        val near = edge.curve.boxOver(minOf(from, to)..maxOf(from, to))?.let { surface.mayMeet(it, tolerance.linear) } ?: true
        val (atFrom, atTo) = if (near) sampled(index - 1) to sampled(index) else continue
        if (atFrom * atTo <= 0.0) {
            narrowed(from, atFrom, to, atTo, ::off)
                .takeIf { (t, value) -> t != edge.start && t != edge.end && abs(value) <= tolerance.linear }?.let { found += it.first }
        }
    }
    return found.distinct()
}

/**
 * Where [off] changes sign between [low] and [high], [atLow] and [atHigh] there, by the Illinois method ([monotoneRoot]),
 * with [off] there: a handful of reads where halving took one a bit of the parameter.
 */
private fun narrowed(low: Double, atLow: Double, high: Double, atHigh: Double, off: (Double) -> Double): Pair<Double, Double> =
    monotoneRoot({ off(it) }, low, high, atLow, atHigh).let { it to off(it) }

private const val CROSSING_SAMPLES = 64
