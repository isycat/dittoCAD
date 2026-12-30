package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.boolean.disambiguated
import dittocad.kernel.boolean.pieceName
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * [body] with the column of a corner that a move sinks into a band round it taken out: the corner of two sides of a
 * bar joined to a collar away from the bar's ends, which pokes out through the collar's wall between its bottom and its
 * top. Once moved inside the collar, the bar's corner edge stops at the collar's bottom and begins again at its top;
 * either side's edges along the bottom and the top run on to the corner edge; the edges up the wall beside the corner
 * go; and the wall's two pieces become one wall, the bottom's two one bottom and the top's two one top, each under the
 * lower name, answering to both, as faces a Boolean merges do.
 *
 * A side whose hole round the collar met the corner joins its outer loop through the gap. A side whose other corner has
 * sunk already is parted in two, below and above the collar: each piece named as a Boolean names the pieces of a face
 * it parts, after the faces of the band that part it from the rest ([pieceName]); [parted] says of each piece the face
 * it was, which the move goes on moving it as. The new corners stand where their faces meet unmoved, and the edges
 * [made] lie on no settled curve yet: the next [Resurfacing] places them on the moved surfaces.
 */
internal class CornerBands(private val body: Body, private val band: Band, private val tolerance: Tolerance) {
    /**
     * One side of the corner: [face], a side of the bar, meets the band's [wall] and [bottom] at [foot], from which the
     * edges between the side and the wall run [ups] to the corner where the [top] is, each with the corner it goes to;
     * the side meets the bottom along [alongBottom] and the top along [alongTop], and the wall meets them along
     * [wallBottom] and [wallTop].
     */
    internal class Side(
        val face: Face,
        val wall: Face,
        val bottom: Face,
        val top: Face,
        val ups: List<Pair<Edge, Vertex>>,
        val edges: SideEdges,
    ) {
        val foot: Vertex get() = edges.foot
        val head: Vertex get() = ups.last().second
        val alongBottom: Edge get() = edges.alongBottom
        val alongTop: Edge get() = edges.alongTop
        val wallBottom: Edge get() = edges.wallBottom
        val wallTop: Edge get() = edges.wallTop
    }

    /** The edges at a side's foot and head, as [Side] names them. */
    internal class SideEdges(val foot: Vertex, val alongBottom: Edge, val wallBottom: Edge, val alongTop: Edge, val wallTop: Edge)

    /** Where the bar's [corner] edge crosses a surface of the band: the point and its parameter. */
    internal class Crossing(val at: Vec3, val t: Double)

    /** A corner's column through a band: the bar's [corner] edge between sides [p] and [q], crossing the band's bottom at [low] and its top at [high]. */
    internal class Band(val corner: Edge, val p: Side, val q: Side, val low: Crossing, val high: Crossing) {
        val faces: List<Face> get() = listOf(p.face, q.face, p.wall, q.wall, p.bottom, q.bottom, p.top, q.top)
    }

    private val cb = Vertex(band.low.at)
    private val ct = Vertex(band.high.at)

    private val corners: List<Edge> = with(band) {
        val curve = corner.curve
        val (first, second) = if (low.t < high.t) (low.t to cb) to (high.t to ct) else (high.t to ct) to (low.t to cb)
        listOf(
            Edge(curve, corner.start, first.first, corner.startVertex, first.second),
            Edge(curve, second.first, corner.end, second.second, corner.endVertex),
        )
    }

    private val runs: Map<Edge, Edge> = with(band) {
        mapOf(
            p.alongBottom to runOn(p.alongBottom, p.foot, cb, tolerance),
            q.alongBottom to runOn(q.alongBottom, q.foot, cb, tolerance),
            p.alongTop to runOn(p.alongTop, p.head, ct, tolerance),
            q.alongTop to runOn(q.alongTop, q.head, ct, tolerance),
        )
    }

    private val acrossBottom = continued(band.p.wallBottom, band.p.foot, band.q.foot, tolerance)
    private val acrossTop = continued(band.p.wallTop, band.p.head, band.q.head, tolerance)

    /** The corners left between two edges of one curve each: where the wall's two pieces met the bottom and the top. */
    val ended: Set<Vertex> get() = with(band) { setOf(p.foot, q.foot, p.head, q.head) }

    /** The edges made: the corner edge's two pieces, the sides' edges along the bottom and the top run on, and the wall's across the corner's gap. */
    val made: Set<Edge> get() = corners.toSet() + runs.values + acrossBottom + acrossTop

    /** The faces parted, by each piece's name the name of the face it was. */
    var parted: Map<FaceName, FaceName> = emptyMap()
        private set

    /** The body with the column taken out; null where a face's loops do not come out as the column's faces may make them. */
    fun result(): Body? = with(band) {
        val replaced: Map<Edge, List<Edge>> = runs.mapValues { listOf(it.value) } + (corner to corners)
        val gone = (p.ups + q.ups).map { it.first }.toSet()
        val wall = merged(p.wall, q.wall, replaced, gone, listOf(acrossBottom, acrossTop)) ?: return null
        val bottom = merged(p.bottom, q.bottom, replaced, gone, listOf(acrossBottom)) ?: return null
        val top = merged(p.top, q.top, replaced, gone, listOf(acrossTop)) ?: return null
        val sides = listOf(p.face, q.face).associateWith { side ->
            val loops = loopsOf(listOf(side), replaced, gone, emptyList()) ?: return null
            when (loops.size - side.loops.size) {
                -1 -> listOf(Face(side.surface, side.forward, loops, side.name, side.origins))
                1 -> if (side.loops.size == 1) partedFace(side, loops, listOf(wall, bottom, top)) else return null
                else -> return null
            }
        }
        val dropped = setOf(q.wall, q.bottom, q.top)
        val changed = mapOf(p.wall to listOf(wall), p.bottom to listOf(bottom), p.top to listOf(top)) + sides
        Body(body.faces.filterNot { it in dropped }.flatMap { face -> changed[face] ?: listOf(face) })
    }

    /** [first] and [second] made one, under the lower name and answering to both, where two of their loops become one. */
    private fun merged(first: Face, second: Face, replaced: Map<Edge, List<Edge>>, gone: Set<Edge>, added: List<Edge>): Face? {
        val loops = loopsOf(listOf(first, second), replaced, gone, added)?.takeIf { it.size == first.loops.size + second.loops.size - 1 }
        val named = minOf(first, second, compareBy { it.name })
        return loops?.let { Face(named.surface, named.forward, it, named.name, first.origins + second.origins) }
    }

    /** The loops of [faces] with [replaced] edges taken for their pieces, those [gone] taken out and [added] ones joined in. */
    private fun loopsOf(faces: List<Face>, replaced: Map<Edge, List<Edge>>, gone: Set<Edge>, added: List<Edge>): List<Loop>? {
        val uses = faces.flatMap { face -> face.loops.flatMap { it.coedges } }.filterNot { it.edge in gone }.flatMap { use ->
            replaced[use.edge]?.let { pieces ->
                if (use.forward) pieces.map { Coedge(it, true) } else pieces.reversed().map { Coedge(it, false) }
            }
                ?: listOf(use)
        }
        return chainedLoops(uses, added)
    }

    /** [side] in a face for each of [loops], each named after the faces of [band] across its edges ([pieceName]). */
    private fun partedFace(side: Face, loops: List<Loop>, band: List<Face>): List<Face> {
        val pieces = loops.map { loop ->
            val edges = loop.coedges.map { it.edge }.toSet()
            val cutters = band.filter { face -> face.edges.any(edges::contains) }.map { it.name }
            val name = pieceName(side.name, cutters)
            Face(side.surface, side.forward, listOf(loop), name, side.origins + name)
        }
        return disambiguated(pieces).also { named -> parted = named.associate { it.name to side.name } }
    }

    /**
     * Finds the column of a corner a move sinks into a band, as [CornerBands] takes it out: an edge between two sides,
     * one moving at least, beside which each side meets a wall, a bottom and a top, the two sides' pieces of each on one
     * surface, where the corner of each side with the wall and the bottom, moved, lies past the other side, and did not.
     */
    internal class Finder(
        private val facesOf: Map<Edge, List<Face>>,
        private val facesAt: Map<Vertex, List<Face>>,
        private val edgesAt: Map<Vertex, List<Edge>>,
        private val moved: CornerParts.Finder.Moved,
        private val tolerance: Tolerance,
    ) {
        /** The first such column of [body]; null where there is none. */
        fun find(body: Body): Band? = find(body.faces)

        fun find(faces: List<Face>): Band? = faces.asSequence().flatMap { it.edges.asSequence() }.distinct()
            .filterNot { it.isClosed }.mapNotNull { corner ->
                facesOf.getValue(corner).takeIf { it.size == 2 && it[0] !== it[1] && !it.all(moved.stays) }?.let { corner to it }
            }.firstNotNullOfOrNull { (corner, pair) -> bandAt(corner, pair[0], pair[1]) }

        private fun bandAt(corner: Edge, p: Face, q: Face): Band? {
            val ends = setOf(corner.startVertex, corner.endVertex)
            val ps = sidesOf(p, q, ends)
            if (ps.isEmpty()) return null
            val qs = sidesOf(q, p, ends)
            return ps.asSequence().flatMap { one -> qs.asSequence().map { one to it } }
                .filter { (one, other) -> paired(one, other) }
                .firstNotNullOfOrNull { (one, other) -> crossed(corner, one, other) }
        }

        /** Each way [face] meets a wall, a bottom and a top at a foot that, moved, lies past [other], as the side of a corner sinking into a band. */
        private fun sidesOf(face: Face, other: Face, ends: Set<Vertex>): List<Side> {
            // Where it lies once moved as well as where it lies: its corners moved, round the box it has.
            val reach = other.edges.flatMap {
                listOf(it.startVertex, it.endVertex)
            }.fold(other.bounds) { box, v -> box.including(moved.cornerOf(v)) }
            return face.loops.asSequence().flatMap { it.coedges.asSequence().map(Coedge::startVertex) }
                .filter { it !in ends && plain(it) && other !in facesAt.getValue(it) }
                .filter { reach.contains(moved.cornerOf(it), it.position.distanceTo(moved.cornerOf(it)) + tolerance.linear) }
                .filter { foot -> passes(foot, other) }
                .flatMap { foot -> sidesAt(face, foot).asSequence() }
                .toList()
        }

        /** Whether [foot], moved, lies past [other]'s surface moved, where it lay within it. */
        private fun passes(foot: Vertex, other: Face): Boolean {
            val sign = if (other.forward) 1.0 else -1.0
            val out = { surface: Surface, at: Vec3 -> outcomeOf { surface.signedDistance(at) * sign }.orNull() }
            return (out(moved.surfaceOf(other), moved.cornerOf(foot)) ?: 0.0) > tolerance.linear &&
                (out(other.surface, foot.position) ?: Double.POSITIVE_INFINITY) <= tolerance.linear
        }

        /** The sides [face] makes at [foot] with either of the two other faces there as the wall, the other the bottom. */
        private fun sidesAt(face: Face, foot: Vertex): List<Side> {
            val others = facesAt.getValue(foot).filter { it !== face }
            return listOf(others[0] to others[1], others[1] to others[0]).mapNotNull { (wall, bottom) ->
                val ups = upFrom(foot, face, wall) ?: return@mapNotNull null
                val head = ups.last().second
                val top = third(head, face, wall)?.takeIf { it !== bottom } ?: return@mapNotNull null
                val edges = between(foot, face, bottom)?.let { alongBottom ->
                    between(foot, wall, bottom)?.let { wallBottom ->
                        between(head, face, top)?.let { alongTop ->
                            between(head, wall, top)?.let { SideEdges(foot, alongBottom, wallBottom, alongTop, it) }
                        }
                    }
                }
                edges?.let { Side(face, wall, bottom, top, ups, it) }
            }
        }

        /** Whether [one] and [other] are the two sides of one band: its wall, bottom and top each in two pieces on one surface. */
        private fun paired(one: Side, other: Side): Boolean {
            val faces = listOf(one.face, other.face, one.wall, other.wall, one.bottom, other.bottom, one.top, other.top)
            return faces.toSet().size == faces.size && alike(one.wall, other.wall) && alike(one.bottom, other.bottom) &&
                alike(one.top, other.top)
        }

        /** The band of sides [p] and [q] where [corner] crosses its bottom and its top, each nearest the sides' corners there; null where it does not. */
        private fun crossed(corner: Edge, p: Side, q: Side): Band? {
            val nearest = { face: Face, near: Vec3 ->
                outcomeOf { crossingsAlong(corner, face.surface, tolerance) }.orNull()
                    ?.minByOrNull { corner.curve.point(it).distanceTo(near) }?.let { Crossing(corner.curve.point(it), it) }
            }
            val low = nearest(p.bottom, (p.foot.position + q.foot.position) / 2.0) ?: return null
            val high = nearest(p.top, (p.head.position + q.head.position) / 2.0) ?: return null
            return Band(corner, p, q, low, high).takeIf { low.at.distanceTo(high.at) > tolerance.linear }
        }

        private fun plain(vertex: Vertex): Boolean = facesAt.getValue(vertex).size == CORNER && edgesAt.getValue(vertex).size == CORNER

        private fun third(vertex: Vertex, one: Face, other: Face): Face? =
            facesAt.getValue(vertex).filterNot { it === one || it === other }.singleOrNull()

        private fun between(vertex: Vertex, one: Face, other: Face): Edge? =
            edgesAt.getValue(vertex).singleOrNull { facesOf.getValue(it).toSet() == setOf(one, other) }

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
            val steps = generateSequence(along(foot, null)?.let { it to otherEnd(it, foot) }) { (edge, at) ->
                along(at, edge)?.takeIf { through(at) }?.let { it to otherEnd(it, at) }
            }.take(edgesAt.size).toList()
            val head = steps.lastOrNull()?.second
            return steps.takeIf { head != null && head !== foot && steps.none { it.first.isClosed } && plain(head) }
        }

        /** Whether [a] and [b] lie on one surface facing one way, as two pieces of a face a corner parts. */
        private fun alike(a: Face, b: Face): Boolean {
            val at = a.edges.first().midpoint
            return coincident(a, b, tolerance) && (a.normalAt(at) dot b.normalAt(at)) > 0.0
        }
    }

    private companion object {
        const val CORNER = 3
    }
}

/** [edge]'s end other than [end]. */
internal fun otherEnd(edge: Edge, end: Vertex): Vertex = if (edge.startVertex === end) edge.endVertex else edge.startVertex

/**
 * An edge on [edge]'s curve going on from its end [at] to [to], where the curve reaches [to]: a wall's foot or top on
 * past where a corner stood. A line between the two where it does not, until a [Resurfacing] finds the curve.
 */
internal fun continued(edge: Edge, at: Vertex, to: Vertex, tolerance: Tolerance): Edge {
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
        else -> straightEdge(at, to)
    }
}

/** [edge] with its end [at] taken on to [to] along its curve where the curve reaches it, else spanned as it was. */
internal fun runOn(edge: Edge, at: Vertex, to: Vertex, tolerance: Tolerance): Edge {
    val raw = edge.curve.parameter(to.position)
    val reaches = edge.curve.point(raw).distanceTo(to.position) <= tolerance.linear && edge.curve.period == null
    return if (edge.endVertex === at) {
        Edge(edge.curve, edge.start, if (reaches && raw > edge.start) raw else edge.end, edge.startVertex, to)
    } else {
        Edge(edge.curve, if (reaches && raw < edge.end) raw else edge.start, edge.end, to, edge.endVertex)
    }
}

/** A line from [from] to [to], an edge's place held until a [Resurfacing] finds its curve. */
internal fun straightEdge(from: Vertex, to: Vertex): Edge {
    val chord = to.position - from.position
    return Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
}

/**
 * The loops [uses] and [added], used the way they join on, make, each from the next use that begins where the last
 * ended; null where they do not close into loops, or an added edge is left over.
 */
internal fun chainedLoops(uses: List<Coedge>, added: List<Edge>): List<Loop>? {
    val from = uses.groupBy { it.startVertex }
    val left = uses.toMutableSet()
    val spare = added.toMutableList()
    val loops = ArrayList<Loop>()
    while (left.isNotEmpty()) {
        val first = left.first()
        val loop = ArrayList<Coedge>()
        var use = first
        do {
            loop += use
            left -= use
            val end = use.endVertex
            use = from[end]?.singleOrNull { it in left || it === first }
                ?: spare.firstOrNull { it.startVertex === end || it.endVertex === end }?.also { spare -= it }?.let {
                    Coedge(
                        it,
                        it.startVertex === end,
                    )
                }
                ?: return null
        } while (use !== first && loop.size <= uses.size + added.size)
        if (use !== first) return null
        loops += Loop(loop)
    }
    return loops.takeIf { spare.isEmpty() }
}

/**
 * [inner] for a body some of whose faces are pieces of a face a change parted ([CornerBands]): each piece, by its name in
 * [from], moves as the face it was.
 */
internal class PartedMove(private val inner: SurfaceMove, private val from: Map<FaceName, FaceName>) : SurfaceMove {
    private val was = LinkedHashMap<Face, Face>()

    private fun asWas(face: Face): Face = from[face.name]?.let { name ->
        was.getOrPut(face) { Face(face.surface, face.forward, face.loops, name, face.origins) }
    } ?: face

    override fun surfaceOf(face: Face): Surface = inner.surfaceOf(asWas(face))

    override fun distanceOf(face: Face): Double = inner.distanceOf(asWas(face))

    override fun forwardOf(face: Face): Boolean = inner.forwardOf(asWas(face))

    val partsMayClose: Boolean = inner.mayCloseInitially

    override fun closesUp(face: Face): Boolean = inner.closesUp(asWas(face))

    override val closing: Boolean get() = inner.closing

    override val railOf: ((Face, Edge) -> Boolean)? get() = inner.railOf?.let { rail -> { face, edge -> rail(asWas(face), edge) } }

    override val keepsRounded: Boolean get() = inner.keepsRounded

    override fun rounds(face: Face, edge: Edge): Boolean = inner.rounds(asWas(face), edge)

    override val flips: Boolean get() = inner.flips

    override val merges: Boolean get() = inner.merges

    override val onItsWay: Boolean get() = inner.onItsWay

    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? = inner.smooth(edge, asWas(a), asWas(b), start, end)

    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = inner.cornerCarried(faces.map(::asWas), p)

    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? = inner.curveCarried(edge, asWas(a), asWas(b))

    override fun curveGone(edge: Edge, a: Face, b: Face): Gone? = inner.curveGone(edge, asWas(a), asWas(b))

    override fun goneAlike(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? =
        inner.goneAlike(edge, asWas(a), asWas(b), start, end)
}
