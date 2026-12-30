package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.CarriedSide
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Side
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.across
import dittocad.kernel.geometry.along
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.breaksCrossed
import dittocad.kernel.geometry.cutAt
import dittocad.kernel.geometry.followed
import dittocad.kernel.geometry.onSide
import dittocad.kernel.geometry.oneLine
import dittocad.kernel.geometry.piecesNear
import dittocad.kernel.geometry.seamed
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * Faces moved by [inner], onto their offsets by [offset], each face that stays and met one of them smoothly carried
 * along the edge the two share ([carried]): its side there goes with the moved face and keeps its slope, so the two still
 * meet smoothly, and its far side stays where it was. A band of a bottle's profile pushed out takes the bands either
 * side with it at their rims, as a sharp edge's faces stretch to meet a face moved. A face that met such a carried face
 * smoothly at a corner the move carries is carried in turn along the edges it shares with them ([carriedBy]), as they
 * went there: a small round that touches the moved face only at that corner, tangent to the faces carried either side.
 * Each face carried is given with its surface now and how each point of it goes.
 */
internal class SmoothNeighbours private constructor(
    private val inner: SurfaceMove,
    private val offset: OffsetMove,
    carried: Map<FaceName, BentFace>,
    private val carriedBy: Map<FaceName, Set<FaceName>>,
    private val tolerance: Tolerance,
    private val loose: Map<Edge, Double>,
) : SurfaceMove {
    class Selection(val candidates: List<Face>, val kept: Set<FaceName> = emptySet())

    private val bent = carried.mapValues { it.value.first }
    private val goes = carried.mapValues { it.value.second }

    override fun surfaceOf(face: Face): Surface = bent[face.name] ?: inner.surfaceOf(face)

    override fun distanceOf(face: Face): Double = inner.distanceOf(face)

    override fun forwardOf(face: Face): Boolean = inner.forwardOf(face)

    override fun closesUp(face: Face): Boolean = inner.closesUp(face)

    override val flips: Boolean get() = inner.flips

    override val merges: Boolean get() = inner.merges

    /** The face of [a] and [b] that moves, where the other is carried along the edge they share. */
    private fun movedBeside(a: Face, b: Face): Face? = listOf(a to b, b to a).firstOrNull { (moved, beside) ->
        beside.name in bent && distanceOf(moved) != 0.0
    }?.first

    /**
     * An edge between a face moved and one carried along it goes with the moved face, along its normal; the seam of a
     * face carried, where it meets itself, goes as the face does there, and so does an edge between a carried face and
     * one it carries in turn.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? = movedBeside(a, b)
        ?.let { moved -> alongMoved(edge, moved, if (moved === a) b else a) }
        ?: a.takeIf { it === b && it.name in bent }?.let { goneWith(edge, it, start, end) }
        ?: carrierOf(a, b)?.let { goneWith(edge, it, start, end) }
        ?: inner.smooth(edge, a, b, start, end)

    /** [edge] gone with the face [moved] along its normal, where the face [beside] carried meets it ([OffsetMove.carriedAlong]). */
    private fun alongMoved(edge: Edge, moved: Face, beside: Face): Curve = movedEdges.getOrPut(Triple(edge, moved, beside)) {
        outcomeOf { offset.carriedAlong(edge, moved, beside, distanceOf(moved)) }
    }.orFail()

    /** Each edge [alongMoved] followed: a split asks it at every way it tries to part a corner on it. */
    private val movedEdges = LinkedHashMap<Triple<Edge, Face, Face>, Outcome<Curve>>()

    override fun curveGone(edge: Edge, a: Face, b: Face): Gone? = if (movedBeside(a, b) != null) {
        null
    } else {
        (a.takeIf { it === b && it.name in bent } ?: carrierOf(a, b))?.let { face ->
            gone.getOrPut(edge) { Gone(tried { goneWith(edge, face, null) }) }
        } ?: inner.curveGone(edge, a, b)
    }

    /** Each edge's curve gone as the face carrying it goes, its ends free ([curveGone]): a move asks it at each corner it checks. */
    private val gone = LinkedHashMap<Edge, Gone>()

    override fun goneAlike(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? =
        carrierOf(a, b)?.let { goneWith(edge, nearerOf(edge, a, b), start, end) } ?: inner.goneAlike(edge, a, b, start, end)

    /**
     * Of [a] and [b], both carried, the one [edge] lay nearer: the edge goes as that face's points there went, and stays
     * as near it as it lay. A file's edge on one face and loose off the other, as a corner patch's edge beside a round,
     * stays on the first: each face carried is fitted to the edge only as near as it must be, and an edge that went as
     * the other did would lie off both.
     */
    private fun nearerOf(edge: Edge, a: Face, b: Face): Face = listOf(a, b).minBy { face -> face.strays[edge] ?: 0.0 }

    /** The face of [a] and [b] that carries the other along the edge they share, itself carried. */
    private fun carrierOf(a: Face, b: Face): Face? = listOf(a to b, b to a).firstOrNull { (carrier, carried) ->
        carriedBy[carried.name]?.contains(carrier.name) == true
    }?.first

    /**
     * [edge] of [face], which is carried: each point of it gone as far as the face's point there went, its ends at its
     * moved corners [start] and [end] where it ends where the edge does.
     */
    private fun goneWith(edge: Edge, face: Face, start: Vec3, end: Vec3): Curve = goneWith(edge, face, start to end)

    /** [edge] of [face] gone as [goneWith] says, its ends at [ends] where it ends where the edge does, or free where null. */
    private fun goneWith(edge: Edge, face: Face, ends: Pair<Vec3, Vec3>?): Curve {
        val gone = goes.getValue(face.name)
        val curve = edge.curve as? BSplineCurve ?: edge.curve.asCubic(edge.start, edge.end, tolerance.linear * AS_CUBIC)
        // Each point is asked its place on the face from that of the point asked nearest it along the edge.
        val beside = (gone as? CarriedFace.Gone)?.along(curve, tolerance.linear + (face.strays[edge] ?: 0.0))
        val goes = beside ?: { t: Double -> gone(curve.point(t)) }
        val whole = abs(edge.start - curve.from) + abs(edge.end - curve.to) <= (curve.to - curve.from) * WHOLE
        val off = ends?.takeIf { whole }?.let { (start, end) ->
            maxOf(start.distanceTo(curve.point(curve.from) + goes(curve.from)), end.distanceTo(curve.point(curve.to) + goes(curve.to)))
        } ?: 0.0
        // A file's edge that lies off its face stays as near. Its ends go to its corners, which that looseness may put a
        // little off where the face's points there went: so far off they may lie, and it no further off anywhere else.
        // A corner where a file's loose edges meet is placed as loosely as they lie, and the edge's ends with it: near
        // them it may leave the face as far as its corners went off, never further than the loosest of those edges.
        val corners = setOf(edge.startVertex, edge.endVertex)
        val atCorners = loose.entries.filter { (other, _) -> other.startVertex in corners || other.endVertex in corners }
            .maxOfOrNull { it.value } ?: 0.0
        // Along it, each point goes as the face's point there went, as near as the edge lay off the face. Its ends go
        // within a share of the resolution, whatever the edge's stray: fitted only as near as the edge lay off the face,
        // they would slide that far along it, off the corner the faces round it place, more the further the face goes.
        val within = Tolerance.DEFAULT.linear * FIT_SHARE + (face.strays[edge] ?: 0.0)
        val atEnds = Tolerance.DEFAULT.linear * EDGE_SHARE
        return curve.followed(goes, within + minOf(off, atCorners), ends?.takeIf { whole }, atEnds + off) ?: run {
            MoveWork.edgesRefused++
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "an edge of a face carried along with one moved beside it cannot follow it",
                listOf(edge.midpoint),
                listOf(face.name),
            )
        }
    }

    /**
     * A corner on an edge between a face moved and one carried along it lies on that edge as it goes: where it was along
     * it, or where the one other face there crosses it. A corner of three faces or more, each moved or carried, all of
     * them smooth there, goes with the moved face along its normal: each carried face's side goes so at the corner, and
     * the faces touch there, crossing nowhere a search could settle on.
     */
    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
        val moved = faces.firstOrNull { distanceOf(it) != 0.0 }
            ?: return inner.cornerCarried(faces, p) ?: p.takeIf { untouched(faces, listOf(it), looseAt(faces, it)) }
        if (faces.size >= CORNER && faces.all { it.name in bent || distanceOf(it) != 0.0 }) {
            return p + moved.normalAt(p) * distanceOf(moved)
        }
        val beside = faces.filter { it.name in bent && it !== moved }
        val besideEdges = beside.flatMapTo(LinkedHashSet()) { it.edges }
        val edge = moved.edges.filter { it in besideEdges }.minByOrNull { it.distanceTo(p) }
            ?: return inner.cornerCarried(faces, p)
        val other = faces.firstOrNull { it !== moved && edge !in it.edges }
        val curve = tried { alongMoved(edge, moved, beside.first { edge in it.edges }) } ?: return null
        val start = p + moved.normalAt(p) * distanceOf(moved)
        return when {
            faces.size == 2 -> curve.point(curve.parameter(start))
            // From the curve's point nearest the corner: a corner a split has placed already lies on it, and is not
            // carried along the moved face's normal again.
            faces.size == CORNER -> other?.let { crossingOn(curve, surfaceOf(it), curve.point(curve.parameter(p)), CROSSING_STEPS) }
            else -> null
        }
    }

    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? = if (a.name in bent || b.name in bent) {
        edge.curve.takeIf { untouched(listOf(a, b), samples(edge), loose[edge] ?: 0.0) }
    } else {
        inner.curveCarried(edge, a, b)
    }

    /**
     * Whether [faces], none of them moved and some carried, lie at [points] where they lay, as near as a file's edge
     * lay to them ([by]): the bend of a face carried fades out before its far edges, which stay where they were. A side
     * carried along a file's loose edge follows it as loosely, and the edge's far end stays as loosely. A flat face the
     * face carried was tangent to there, as a bottle's top to the lip's round, is met along no line a search could
     * settle on, and the edge stays as it was.
     */
    private fun untouched(faces: List<Face>, points: List<Vec3>, by: Double): Boolean = faces.any { it.name in bent } && faces.all { face ->
        distanceOf(face) == 0.0 &&
            points.all { abs(surfaceOf(face).signedDistance(it) - face.surface.signedDistance(it)) <= tolerance.linear + by }
    }

    /** How loose the file's edges between two of [faces] that end at [p] lie, the loosest of them. */
    private fun looseAt(faces: List<Face>, p: Vec3): Double = loose.entries.filter { (edge, _) ->
        faces.count { edge in it.edges } >= 2 &&
            listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(p) <= tolerance.linear }
    }.maxOfOrNull { it.value } ?: 0.0

    companion object {
        /**
         * [inner], each face of [body] that stays and meets a face [offset] moves smoothly carried along the edges the
         * two share, but for those [inner] makes anew (in [selection]), where it can be: a B-spline, a B-spline's offset, a
         * cone, a cylinder or a torus whose edge with the moved face runs along a line of its parameters. A face that
         * cannot is left as it is, and the move says where it parts. Two such faces side by side, as two rounds a file
         * writes along one edge, go alike along the edge they share ([sharedWith]).
         */
        fun around(body: Body, inner: SurfaceMove, offset: OffsetMove, selection: Selection, tolerance: Tolerance): SurfaceMove {
            val facesOf = facesOfEdges(body)
            val kept = selection.kept
            val moving = selection.candidates.filter {
                MoveWork.smoothCandidates++
                offset.distanceOf(it) != 0.0
            }
            val besides = moving.flatMap { moved ->
                moved.edges.mapNotNull { edge ->
                    facesOf.getValue(edge).firstOrNull { other ->
                        other !== moved && offset.distanceOf(other) == 0.0 && other.name !in kept &&
                            smoothAlong(edge, moved, other, tolerance)
                    }?.let { it to (edge to moved) }
                }
            }.groupBy({ it.first }, { it.second })
            val (first, beside) = firstRing(besides, facesOf, offset, tolerance, body.looseness)
            // The second ring is of faces along the first's edges, asked about the moved faces' corners found once.
            val corners = corners(moving)
            val second = first.keys.flatMap { name -> body.facesCalled(name) }.flatMap { it.edges }.flatMap { facesOf.getValue(it) }
                .distinct().filter { face ->
                    offset.distanceOf(face) == 0.0 && face.name !in kept && face.name !in first && face !in besides
                }.sortedWith(body.inBodyOrder)
                .mapNotNull { face -> secondRing(face, facesOf, first.keys, corners, tolerance)?.let { face to it } }
            val going = Going(offset::distanceOf, first)
            val then = second.mapNotNull { (face, along) ->
                carriedOf(face, along, going, tolerance, body.looseness)?.let { face.name to it }
            }.toMap()
            val all = first + then
            val carriedBy = beside + second.filter { (face, _) -> face.name in then }
                .associate { (face, along) -> face.name to along.map { it.second.name }.toSet() }
            if (all.isEmpty()) return inner
            MoveWork.neighboursCarried++
            return SmoothNeighbours(inner, offset, all, carriedBy, tolerance, body.looseness)
        }

        /**
         * Each face of [besides] carried along its edges with the faces moved beside it, and in turn along its edges with
         * the faces carried before it, as those went there ([sharedWith]); with the faces each was carried along so.
         */
        private fun firstRing(
            besides: Map<Face, List<Pair<Edge, Face>>>,
            facesOf: Map<Edge, List<Face>>,
            offset: OffsetMove,
            tolerance: Tolerance,
            loose: Map<Edge, Double>,
        ): Pair<Map<FaceName, BentFace>, Map<FaceName, Set<FaceName>>> =
            besides.entries.fold(emptyMap<FaceName, BentFace>() to emptyMap()) { (done, by), (face, along) ->
                val shared = sharedWith(face, along, facesOf, done.keys)
                val going = Going(offset::distanceOf, done)
                val withShared = shared.takeIf { it.isNotEmpty() }?.let { carriedOf(face, along + it, going, tolerance, loose) }
                when {
                    withShared != null -> (done + (face.name to withShared)) to (by + (face.name to shared.map { it.second.name }.toSet()))
                    else -> carriedOf(face, along, going, tolerance, loose)?.let { (done + (face.name to it)) to by } ?: (done to by)
                }
            }

        /** [face] carried along each of [along], an edge with the face beside it there, as those go ([going]); null where it cannot be. */
        private fun carriedOf(
            face: Face,
            along: List<Pair<Edge, Face>>,
            going: Going,
            tolerance: Tolerance,
            loose: Map<Edge, Double>,
        ): BentFace? =
            CarriedFace.of(face, along, tolerance, loose)?.let { carrying -> carrying.carried(going)?.let { it to carrying.goneTo(it) } }

        /**
         * The edges but [along] that [face] shares with faces carried already ([done]), each with that face, smooth or
         * not: carried along them too, as those went there, the two go alike along the edge between them, and neither
         * bend parts from the other's. Where it cannot be carried so, it is carried along [along] alone.
         */
        private fun sharedWith(
            face: Face,
            along: List<Pair<Edge, Face>>,
            facesOf: Map<Edge, List<Face>>,
            done: Set<FaceName>,
        ): List<Pair<Edge, Face>> = face.edges.filter { edge -> along.none { it.first === edge } }.mapNotNull { edge ->
            facesOf.getValue(edge).firstOrNull { other -> other !== face && other.name in done }?.let { edge to it }
        }

        private fun corners(moving: List<Face>): Set<Vertex> =
            moving.flatMap { it.edges }.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }

        /**
         * The edges [face] shares with faces of the first ring, named in [first], that it meets smoothly, each with that
         * face: where one of them ends at one of the moved faces' [corners], the face is carried along them in turn.
         */
        private fun secondRing(
            face: Face,
            facesOf: Map<Edge, List<Face>>,
            first: Set<FaceName>,
            corners: Set<Vertex>,
            tolerance: Tolerance,
        ): List<Pair<Edge, Face>>? = face.edges.also { MoveWork.secondRingsAsked++ }.mapNotNull { edge ->
            facesOf.getValue(edge).firstOrNull { other ->
                other !== face && other.name in first && smoothAlong(edge, other, face, tolerance)
            }?.let { edge to it }
        }.takeIf { pairs -> pairs.any { (edge, _) -> edge.startVertex in corners || edge.endVertex in corners } }

        /** How near its curve's ends, as a share of the curve, an edge ends for its curve's ends to be its corners. */
        private const val WHOLE = 1e-9
        private const val CORNER = 3
        private const val CROSSING_STEPS = 12
    }
}

/**
 * The share of the model's resolution an edge carried with a face, and a face's side carried along an edge, each follow
 * where they go within, past how far off the edge lay: the edge lies on the face beside, itself fitted so near, and the
 * two misses add. The resolution, not the coarser one a solid with a file's loose edges is worked at: an edge that lay on
 * a face stays on it, however loose its other edges.
 */
private const val FIT_SHARE = 0.5

/**
 * The share of the model's resolution an edge carried with a face follows the face's points within: the face beside it,
 * fitted within [FIT_SHARE] to where the first went along it, and the edge between the points it is fitted at, take the
 * rest.
 */
private const val EDGE_SHARE = 0.25

/** A face's surface carried, and how each point of the face goes. */
internal typealias BentFace = Pair<Surface, (Vec3) -> Vec3>

/** Points along [edge], [count] pieces of it apart. */
private fun samples(edge: Edge, count: Int = SAMPLES): List<Vec3> =
    (0..count).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / count) }

/** How many sides carried along an edge, by how far, are kept: the trial moves of one move ask each several times over. */
private const val KEPT_CARRIED = 4

/** How many points along an edge its carried side is fitted to, and an edge kept beside it is checked at. */
private const val SAMPLES = 48

/**
 * A face beside faces moved, which met each of them smoothly, made ready to be carried along each of [sides], the edges
 * it shares with them along one line of its parameters, on [laid], the B-spline its surface is written as: what of that
 * does not depend on how far they move, worked out once for every move of a walk, a range or a drag ([FaceWork]).
 */
internal class CarriedFace private constructor(private val laid: Laid, private val sides: List<EdgeSide>) {
    /**
     * The face's surface carried along each side in turn as [offset] moves the faces beside it, made finer along the side
     * until its points there follow the moved faces as near as the edges lay to them; each side from where the sides
     * before it left the face. Null where an edge runs along no line of its parameters, or it cannot be made to follow.
     */
    fun carried(offset: OffsetMove): Surface? = carried(Going(offset::distanceOf))

    /** The face's surface carried along each side in turn as the faces beside it go as [going] says; null where it cannot be. */
    fun carried(going: Going): Surface? = sides.fold(laid.spline as BSplineSurface?) { carrying, side ->
        carrying?.let { side.carried(it, going) }
    }?.let(laid.surfaceOf)

    /**
     * How a point of the face goes, its surface carried onto [now] (as [carried] made it): to the point of [now] at the
     * parameters it had on the surface as written.
     */
    fun goneTo(now: Surface): Gone = Gone(laid, laid.surfaceOf(laid.spline), now)

    /** How a point of a face goes whose surface, [was] as written, is carried onto [now]: [CarriedFace.goneTo]. */
    class Gone(private val laid: Laid, private val was: Surface, private val now: Surface) : (Vec3) -> Vec3 {
        override fun invoke(p: Vec3): Vec3 = at(laid.paramsOf(p))

        /**
         * How each point of [curve] goes, an edge of the face that lies [within] of it, by its parameter: the first
         * asked is searched for over the whole surface, each after it from the place of the point asked nearest it
         * along the curve, which lies beside it on the face. An edge followed at thousands of points asked a whole
         * search for each.
         */
        fun along(curve: Curve, within: Double): (Double) -> Vec3 {
            val asked = ArrayList<Pair<Double, Vec2>>()
            return { t ->
                val at = asked.binarySearch { it.first.compareTo(t) }
                val p = curve.point(t)
                val uv = when {
                    at >= 0 -> asked[at].second
                    asked.isEmpty() -> laid.paramsOf(p)
                    else -> {
                        val after = -at - 1
                        val near = listOfNotNull(asked.getOrNull(after - 1), asked.getOrNull(after)).minBy { abs(it.first - t) }
                        laid.paramsNear(p, near.second, within)
                    }
                }
                if (at < 0) asked.add(-at - 1, t to uv)
                at(uv)
            }
        }

        private fun at(uv: Vec2): Vec3 = now.point(uv) - was.point(uv)
    }

    /**
     * A B-spline [spline], [paramsOf] its parameters of a point of the face, [paramsNear] those searched for first from
     * the parameters of a point beside it, taken where they come within a distance of the point, and [surfaceOf] the
     * face's surface it is the base of.
     */
    class Laid(
        val spline: BSplineSurface,
        val paramsOf: (Vec3) -> Vec2,
        val paramsNear: (Vec3, Vec2, Double) -> Vec2,
        val surfaceOf: (BSplineSurface) -> Surface,
    )

    /**
     * The edges [along] of [face], each with the face moved beside it there and how [loose] it lies, that run along one
     * line of [laid]'s parameters, read on it once: where along them and where the face's other edges lie in its
     * parameters, and the moved faces' normals at each point they are fitted to. Carried together, they go as one side:
     * a corner between two of them goes once, and the side has no step at it to follow.
     */
    class EdgeSide(
        private val laid: Laid,
        face: Face,
        private val along: List<Pair<Edge, Face>>,
        private val tolerance: Tolerance,
        private val loose: List<Double>,
    ) {
        private val edges = along.map { it.first }
        private val edgeSet = edges.toSet()
        private val others = face.edges.filter { it !in edgeSet }

        /** Where the middles of the face's other edges lie: the side of a cut the face keeps. */
        private val inside = others.map { laid.paramsOf(it.midpoint) }

        private val params = laid.spline.seamed(
            along.zip(loose).flatMap { (pair, by) ->
                paramsAlong(laid, pair.first, by)
            },
            inside,
            ON_SIDE,
        )

        /** The face's other edges, but at their ends, which may be the side's, each edge's points in a run of their own. */
        private val staying = others.map { other -> samples(other).drop(1).dropLast(1).map(laid.paramsOf) }

        /** The face's edges that the side does not meet, which stay where they are: a bend fades out short of them. */
        private val apart = edges.flatMap { listOf(it.startVertex, it.endVertex) }.toSet().let { ends ->
            face.edges.filter { it.startVertex !in ends && it.endVertex !in ends }
                .flatMap { other -> (0..FEW).map { other.curve.point(other.start + (other.end - other.start) * it / FEW) } }
                .map(laid.paramsOf)
        }

        /**
         * Each edge's points fitted to, with the moved face beside it there and how loose the edge lies. Its ends are its
         * corners: two edges a file ends loosely about one corner ask it the one move, not each their own a hair apart.
         */
        private val within = along.zip(loose).flatMap { (pair, by) ->
            val edge = pair.first
            val all = samples(edge, SAMPLES shl DENSER)
            // An end the file left loosely off its corner is asked at the corner; one on it, where it is.
            val at = { end: Vec3, corner: Vertex -> if (end.distanceTo(corner.position) <= tolerance.linear) end else corner.position }
            (listOf(at(all.first(), edge.startVertex)) + all.drop(1).dropLast(1) + at(all.last(), edge.endVertex))
                .map { Triple(it, pair.second, by) }
        }
        private val withinParams = within.map { laid.paramsOf(it.first) }

        /** Which of [within] are the edges' corners: asked as near as a tight edge's points, however loose the edge. */
        private val atCorners = along.flatMap { (edge, _) -> listOf(edge.startVertex.position, edge.endVertex.position) }
            .let { ends -> within.map { (p, _, _) -> ends.any { it == p } } }
        private val normals by lazy { within.map { (p, moved, _) -> moved.normalAt(p) } }

        /**
         * Where each edge crosses a line of its moved face's B-spline at which the face is no more than once smooth, in
         * the face's parameters, with that face: the moved face's offset kinks there, and the side with it.
         */
        private val breaks by lazy {
            along.flatMap { (edge, beside) ->
                (beside.surface as? BSplineSurface)?.breaksCrossed(edge.curve, edge.start, edge.end, SAMPLES).orEmpty()
                    .map { t -> beside to laid.paramsOf(edge.curve.point(t)) }
            }
        }

        /**
         * Where each edge beside a face carried itself crosses a line at which that face's carried B-spline kinks, read
         * in the face's parameters as written, which its carried surface keeps: it kinked there where the face it was
         * carried along did, and this side, going as it went, kinks there too.
         */
        private fun carriedBreaks(going: Going): List<Vec2> =
            along.filter { (_, beside) -> going.carries(beside) }.flatMap { (edge, beside) ->
                going.surfaceOf(beside)?.splineBase
                    ?.breaksCrossed(
                        edge.curve,
                        edge.start,
                        edge.end,
                        SAMPLES,
                        kinked = true,
                        paramsOf = beside.surface::parameters,
                    ).orEmpty()
                    .map { t -> laid.paramsOf(edge.curve.point(t)) }
            }

        /** The faces moved beside the side, each once: how far each goes is what a carried side is kept by. */
        private val moved = along.map { it.second }.distinct()

        /** The side read on the face's own B-spline, the first carried along: every move begins from it. */
        private val first by lazy { cutOf(laid.spline) }

        /** The face's surface as it was, before any side of it was carried: what each side's move is measured from. */
        private val was by lazy { laid.surfaceOf(laid.spline) }

        /** [whole] carried along the side as each face beside it goes as [going] says; null where it cannot be. */
        fun carried(whole: BSplineSurface, going: Going): BSplineSurface? =
            (if (whole === laid.spline) first else cutOf(whole))?.carried(going)

        /** [whole] cut where the side runs inside it, made ready to be carried along the side the edges then are. */
        private fun cutOf(whole: BSplineSurface): Cut? =
            whole.cutAt(params, inside, ON_SIDE, ends)?.let { (surface, side) -> Cut(surface, side) }

        /**
         * Where the side's ends lie in the face's parameters: the corners at the ends of its run of edges, which the faces
         * round them share. The side is carried along the line through them, not through the points a file's loose edge
         * strays to between them.
         */
        private val ends = edges.flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount()
            .filterValues { it == 1 }.keys.map { laid.paramsOf(it.position) }
            .let { laid.spline.seamed(it, inside, ON_SIDE) }

        /** [surface] with the side along [side], ready to be carried. */
        private inner class Cut(private val surface: BSplineSurface, private val side: Side) {
            private val shaped = laid.surfaceOf(surface)
            private val stays = staying.flatten().filter { onSide(surface, side, it) }.map { side.along(it) to Vec3.ZERO }

            /** Where along the side the face's other edges along it run: the face is there, and no edge is run on past it into them. */
            private val held = staying.filter { run -> run.isNotEmpty() && run.all { onSide(surface, side, it) } }
                .map { run -> run.minOf(side::along)..run.maxOf(side::along) }

            /** Where along the side its own edges run: an edge run on past its end into the next one is that one. */
            private val spans = edges.map { edge ->
                samples(edge).map(laid.paramsOf).let { run -> run.minOf(side::along)..run.maxOf(side::along) }
            }
            private val carrying = CarriedSide(surface, side, strip())
            private val sides = withinParams.map { surface.onSide(side, it) }

            // The side's own points go as the edges' do: a file's edge that lies off its faces stays as near. Where the
            // file's edge lies too loosely for a side to be fitted so near, it is fitted as loosely as the edge lies.
            private val gaps = sides.zip(within) { uv, (p, _, _) -> gapAt(uv, p, 0.0) }
            private val looseGaps = sides.zip(within) { uv, (p, _, by) -> gapAt(uv, p, by) }

            /** The loose gaps, but at the side's corners, which the faces round them meet at: there as near as a tight edge's. */
            private val cornersTight = looseGaps.indices.map { i -> if (atCorners[i]) gaps[i] else looseGaps[i] }

            private fun gapAt(uv: Vec2, p: Vec3, loose: Double): Double =
                was.point(uv).distanceTo(p) + Tolerance.DEFAULT.linear * FIT_SHARE + loose

            /**
             * How far the face's point at [uv] has gone already, a side carried before this one having taken it: a corner
             * between two sides carried in turn goes once, not once for each.
             */
            private fun gone(uv: Vec2): Vec3 = shaped.point(uv) - was.point(uv)

            /**
             * How far across the side the bend may fade out: [STRIP] of the way to the nearest of the face's edges that
             * the side does not meet, or of the surface across where there is none.
             */
            private fun strip(): Double {
                val span = if (side == Side.START_U || side == Side.END_U) surface.spanU else surface.spanV
                val across = span.endInclusive - span.start
                val nearest = apart.filter { !onSide(surface, side, it) }
                    .minOfOrNull { uv -> abs(side.across(uv) - side.across(surface.onSide(side, uv))) }
                return minOf(nearest ?: across, across) * STRIP
            }

            /**
             * The side fitted to the edges' points each gone as its face beside goes there ([going]), and its net made
             * finer along it where it misses them, until it follows them as near as the edges lay to their faces. Beside
             * faces moved, each edge's curve run on past its ends, as far as the face's surface runs on with it and no
             * further than the face's next edge along the side, goes too, as the edge carried does there
             * ([runOnPoints], put back onto the moved face as the edge carried is): a corner that slides along it past
             * its end lies on both. Fitted loosely, the side's corners are still fitted tight. Beside faces carried themselves,
             * the side's corners are corners those carry, and nothing is run on.
             */
            fun carried(going: Going): BSplineSurface? {
                val key = going.keyOf(moved)
                lately.firstOrNull { it.first == key }?.let { return it.second }
                return carriedAnew(going).also { made -> lately = (listOf(key to made) + lately).take(KEPT_CARRIED) }
            }

            /** The sides carried lately, each with how far the faces beside went ([Going.keyOf]), newest first: a move asks the same again. */
            @kotlin.concurrent.Volatile
            private var lately: List<Pair<List<Any?>, BSplineSurface?>> = emptyList()

            private fun carriedAnew(going: Going): BSplineSurface? {
                MoveWork.sidesCarried++
                val past = along.zip(loose).filter { (pair, _) -> !going.carries(pair.second) }.flatMap { (pair, by) ->
                    val (edge, beside) = pair
                    runOnPoints(edge.curve, going.distanceOf(beside), SAMPLES, beside.surface).filter { p ->
                        was.point(was.parameters(p)).distanceTo(p) <= tolerance.linear &&
                            side.along(laid.paramsOf(p)).let { t -> (held + spans).none { t in it } }
                    }.map { Triple(it, beside, by) }
                }
                val pastSides = past.map { surface.onSide(side, laid.paramsOf(it.first)) }
                val points = within.map { it.first } + past.map { it.first }
                val feet = sides + pastSides
                val goes = within.indices.map { i ->
                    val (p, beside, _) = within[i]
                    if (going.carries(beside)) going.at(beside, p) else normals[i] * going.distanceOf(beside)
                } + past.map { (p, beside, _) -> beside.normalAt(p) * going.distanceOf(beside) }
                val moves = feet.zip(goes) { uv, by -> side.along(uv) to by - gone(uv) } + stays
                // A moved face's offset kinks where it is no more than once smooth: the side may kink there too.
                val kinks = breaks.filter { (beside, _) -> !going.carries(beside) && going.distanceOf(beside) != 0.0 }
                    .map { (_, uv) -> side.along(uv) } + carriedBreaks(going).map(side::along)
                val asked = feet.map { side.along(it) }.distinct().sorted()
                val fitted = { near: List<Double> ->
                    val gapsAll = near + pastSides.zip(past) { uv, (p, _, by) -> gapAt(uv, p, if (near === gaps) 0.0 else by) }
                    val misses = { made: BSplineSurface ->
                        val carried = laid.surfaceOf(made)
                        feet.indices.filter { carried.point(feet[it]).distanceTo(points[it] + goes[it]) > gapsAll[it] }
                    }
                    generateSequence(emptyList<Double>() to carrying.carried(moves, kinks = kinks)) { (knots, made) ->
                        val missed = made?.let(misses)?.takeIf { it.isNotEmpty() } ?: return@generateSequence null
                        val more = made.piecesNear(side, asked, missed.map { side.along(feet[it]) })
                            .map { (a, b) -> (a + b) / 2 }
                        (knots + more).let { all -> all to carrying.carried(moves, knots = all, kinks = kinks) }
                    }.take(FINER + 1).last().second?.takeIf { misses(it).isEmpty() }
                }
                return fitted(gaps) ?: cornersTight.takeIf { it != gaps }?.let(fitted)
                    ?: looseGaps.takeIf { it != cornersTight }?.let(fitted)
            }
        }
    }

    companion object {
        /**
         * [face] made ready to be carried along each of [along], an edge with the face moved beside it, within
         * [tolerance] and as [loose] as a file's edges lie; kept with the face for the same edges and faces. The edges
         * along one line of its parameters are one side. Null where its surface is none a side can be carried on: a
         * B-spline, a B-spline's offset, a cone, a cylinder or a torus.
         */
        fun of(face: Face, along: List<Pair<Edge, Face>>, tolerance: Tolerance, loose: Map<Edge, Double>): CarriedFace? {
            val near = along.map { (edge, _) -> loose[edge] ?: 0.0 }
            return face.carriedAmong.of(Triple(along, tolerance, near)) {
                laidOf(face)?.let { laid ->
                    MoveWork.sidesReadied++
                    val lines = lines(laid, face, along.zip(near))
                    CarriedFace(laid, lines.map { line -> EdgeSide(laid, face, line.map { it.first }, tolerance, line.map { it.second }) })
                }
            }
        }

        /**
         * [along], each edge with its moved face and looseness, put together where they run along one line of [laid]'s
         * parameters, in the order their first edges come: each line is carried as one side.
         */
        private fun lines(laid: Laid, face: Face, along: List<Pair<Pair<Edge, Face>, Double>>): List<List<Pair<Pair<Edge, Face>, Double>>> {
            val inside = face.edges.map { laid.paramsOf(it.midpoint) }
            val paramsOf = along.associate { (pair, by) ->
                pair.first to laid.spline.seamed(paramsAlong(laid, pair.first, by), inside, ON_SIDE)
            }
            val onOne = { line: List<Pair<Pair<Edge, Face>, Double>> ->
                laid.spline.oneLine(line.flatMap { paramsOf.getValue(it.first.first) }, ON_SIDE)
            }
            return along.fold(emptyList()) { lines, edge ->
                val at = lines.indexOfFirst { line -> onOne(line + edge) }
                if (at < 0) lines + listOf(listOf(edge)) else lines.mapIndexed { i, line -> if (i == at) line + edge else line }
            }
        }

        /**
         * Where along [edge] [laid]'s parameters lie, a point a piece of it. A file's edge lying [loose] off its faces
         * that runs along no one line of them within [ON_SIDE], but lies all along within its reach ([looseReach]) of
         * the line its ends lie on, as a round's rail written off it, is read on that line.
         */
        private fun paramsAlong(laid: Laid, edge: Edge, loose: Double): List<Vec2> {
            val points = samples(edge)
            val params = points.map(laid.paramsOf)
            if (loose == 0.0 || laid.spline.oneLine(params, ON_SIDE)) return params
            val was = laid.surfaceOf(laid.spline)
            val (first, last) = params.first() to params.last()
            val reach = looseReach(loose)
            val ways = listOf(
                Triple(laid.spline.spanU, abs(first.x - last.x)) { uv: Vec2 -> Vec2((first.x + last.x) / 2, uv.y) },
                Triple(laid.spline.spanV, abs(first.y - last.y)) { uv: Vec2 -> Vec2(uv.x, (first.y + last.y) / 2) },
            )
            return ways.filter { (span, apart, _) -> apart <= ON_SIDE * (span.endInclusive - span.start) }
                .map { (_, _, onto) -> params.map(onto) }
                .firstOrNull { line -> line.zip(points).all { (uv, p) -> was.point(uv).distanceTo(p) <= reach } }
                ?: params
        }

        /** [face]'s surface written as a B-spline, with its parameters and the way back to a surface of its kind. */
        private fun laidOf(face: Face): Laid? = when (val surface = face.surface) {
            is BSplineSurface -> laid(surface) { it }
            is OffsetSurface -> Laid(surface.base, surface::parameters, surface::parametersNear) { OffsetSurface(it, surface.distance) }
            is Cone -> heights(face) { surface.parameters(it).y }.let { (from, to) ->
                surface.written(face.edges.first().midpoint, from, to).let { laid(it) { s -> s } }
            }
            is Cylinder -> heights(face) { surface.parameters(it).y }.let { (from, to) ->
                surface.written(face.edges.first().midpoint, from, to, outward = true).let { laid(it) { s -> s } }
            }
            // A torus is written whole, its seams away from the face: the edge carried runs round it, and it is cut there.
            is Torus -> surface.written(face.edges.first().midpoint, outward = true).let { laid(it) { s -> s } }
            else -> null
        }

        /** [spline] laid with its own parameters, the base of the surface [surfaceOf] makes of it. */
        private fun laid(spline: BSplineSurface, surfaceOf: (BSplineSurface) -> Surface): Laid =
            Laid(spline, spline::parameters, { p, near, within -> spline.parametersNear(p, near, within) }, surfaceOf)

        /** The lowest and highest of [height] over [face]'s edges. */
        private fun heights(face: Face, height: (Vec3) -> Double): Pair<Double, Double> =
            face.edges.flatMap { samples(it) }.map(height).let { it.min() to it.max() }

        /** Whether [uv] lies on [side] of [surface], within [ON_SIDE] of its span across. */
        private fun onSide(surface: BSplineSurface, side: Side, uv: Vec2): Boolean =
            (if (side == Side.START_U || side == Side.END_U) surface.spanU else surface.spanV).let { span ->
                abs(side.across(uv) - side.across(surface.onSide(side, uv))) <= ON_SIDE * (span.endInclusive - span.start)
            }

        /** How near a line of a surface's parameters, as a share of their span, an edge along it lies. */
        private const val ON_SIDE = 1e-3

        /** How many pieces of an edge the face's other edges are read at, to keep a bend short of them. */
        private const val FEW = 8

        /** How much of the way to the face's nearest edge it does not meet a carried side's bend fades over. */
        private const val STRIP = 0.5

        /** How many times a carried side's net is made finer along it, where it misses the edge, before it is given up. */
        private const val FINER = 8

        /** How many times as many points as [SAMPLES] an edge's carried side is fitted to and checked at, as a power of two. */
        private const val DENSER = 3
    }
}

/**
 * How the faces beside a carried face go, at the points of the edges they share with it: a face moved along its normal as
 * far as [distanceOf] says, a face carried itself ([carried]) onto its surface now, each point of it gone as it says.
 */
internal class Going(val distanceOf: (Face) -> Double, private val carried: Map<FaceName, BentFace> = emptyMap()) {
    /** What a side carried as [faces] go is kept by: each one's surface now where it is carried, else how far it goes. */
    fun keyOf(faces: List<Face>): List<Any?> = faces.map { carried[it.name]?.first ?: distanceOf(it).toRawBits() }

    /** Whether [beside] is carried itself, not moved. */
    fun carries(beside: Face): Boolean = beside.name in carried

    /** Where [beside]'s point at [p] went, as it was carried. */
    fun at(beside: Face, p: Vec3): Vec3 = carried[beside.name]?.second?.invoke(p) ?: Vec3.ZERO

    /** [beside]'s surface as it was carried; null where it is not carried. */
    fun surfaceOf(beside: Face): Surface? = carried[beside.name]?.first
}
