package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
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
import dittocad.kernel.geometry.cutAt
import dittocad.kernel.geometry.followed
import dittocad.kernel.geometry.onSide
import dittocad.kernel.geometry.oneLine
import dittocad.kernel.geometry.seamed
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

/**
 * Faces moved by [inner], onto their offsets by [offset], each face that stays and met one of them smoothly carried
 * along the edge the two share ([bent]): its side there goes with the moved face and keeps its slope, so the two still
 * meet smoothly, and its far side stays where it was. A band of a bottle's profile pushed out takes the bands either
 * side with it at their rims, as a sharp edge's faces stretch to meet a face moved.
 */
internal class SmoothNeighbours private constructor(
    private val inner: SurfaceMove,
    private val offset: OffsetMove,
    private val bent: Map<FaceName, Surface>,
    private val tolerance: Tolerance,
    private val loose: Map<Edge, Double>,
) : SurfaceMove {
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
     * face carried, where it meets itself, goes as the face does there.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve = movedBeside(a, b)
        ?.let { moved -> offset.carriedAlong(edge, moved, if (moved === a) b else a, distanceOf(moved)) }
        ?: a.takeIf { it === b && it.name in bent }?.let { seamOf(edge, it, start, end) }
        ?: inner.smooth(edge, a, b, start, end)

    /**
     * The seam [edge] of [face], carried along a side: each point of it gone as far as the face's point there went, its
     * ends at its moved corners [start] and [end] where it ends where the edge does.
     */
    private fun seamOf(edge: Edge, face: Face, start: Vec3, end: Vec3): Curve {
        val (was, now) = face.surface to bent.getValue(face.name)
        val curve = edge.curve as? BSplineCurve ?: edge.curve.asCubic(edge.start, edge.end, tolerance.linear)
        val goes = { t: Double -> was.parameters(curve.point(t)).let { uv -> now.point(uv) - was.point(uv) } }
        // A file's seam that lies off its face stays as near. Its ends go to its corners, which that looseness may put a
        // little off where the face's points there went: so far off they may lie, and it no further off anywhere else.
        val within = tolerance.linear + (loose[edge] ?: 0.0)
        val whole = abs(edge.start - curve.from) + abs(edge.end - curve.to) <= (curve.to - curve.from) * WHOLE
        val off = if (whole) {
            maxOf(start.distanceTo(curve.point(curve.from) + goes(curve.from)), end.distanceTo(curve.point(curve.to) + goes(curve.to)))
        } else {
            0.0
        }
        return curve.followed(goes, within, (start to end).takeIf { whole }, within + off) ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the seam of a face carried along with one moved beside it cannot follow it",
            listOf(edge.midpoint),
            listOf(face.name),
        )
    }

    /**
     * A corner on an edge between a face moved and one carried along it lies on that edge as it goes: where it was along
     * it, or where the one other face there crosses it.
     */
    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
        val moved = faces.firstOrNull { distanceOf(it) != 0.0 }
            ?: return inner.cornerCarried(faces, p) ?: p.takeIf { untouched(faces, listOf(it)) }
        val beside = faces.filter { it.name in bent && it !== moved }
        val edge = moved.edges.filter { edge -> beside.any { edge in it.edges } }.minByOrNull { it.distanceTo(p) }
            ?: return inner.cornerCarried(faces, p)
        val other = faces.firstOrNull { it !== moved && edge !in it.edges }
        val curve = tried { offset.carriedAlong(edge, moved, beside.first { edge in it.edges }, distanceOf(moved)) } ?: return null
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
        edge.curve.takeIf { untouched(listOf(a, b), samples(edge)) }
    } else {
        inner.curveCarried(edge, a, b)
    }

    /**
     * Whether [faces], none of them moved and some carried, lie at [points] where they lay, as near as a file's edge
     * lay to them: the bend of a face carried fades out before its far edges, which stay where they were. A flat face
     * the face carried was tangent to there, as a bottle's top to the lip's round, is met along no line a search could
     * settle on, and the edge stays as it was.
     */
    private fun untouched(faces: List<Face>, points: List<Vec3>): Boolean = faces.any { it.name in bent } && faces.all { face ->
        distanceOf(face) == 0.0 &&
            points.all { abs(surfaceOf(face).signedDistance(it) - face.surface.signedDistance(it)) <= tolerance.linear }
    }

    companion object {
        /**
         * [inner], each face of [body] that stays and meets a face [offset] moves smoothly carried along the edges the
         * two share, but for those [inner] makes anew ([kept]), where it can be: a B-spline, a B-spline's offset, a
         * cone, a cylinder or a torus whose edge with the moved face runs along a line of its parameters. A face that
         * cannot is left as it is, and the move says where it parts.
         */
        fun around(body: Body, inner: SurfaceMove, offset: OffsetMove, kept: Set<FaceName>, tolerance: Tolerance): SurfaceMove {
            val facesOf = facesOfEdges(body)
            val besides = body.faces.filter { offset.distanceOf(it) != 0.0 }.flatMap { moved ->
                moved.edges.mapNotNull { edge ->
                    facesOf.getValue(edge).firstOrNull { other ->
                        other !== moved && offset.distanceOf(other) == 0.0 && other.name !in kept &&
                            smoothAlong(edge, moved, other, tolerance)
                    }?.let { it to (edge to moved) }
                }
            }.groupBy({ it.first }, { it.second })
            val bent = besides.mapNotNull { (face, along) ->
                CarriedFace.of(face, along, tolerance, body.looseness)?.carried(offset)?.let { face.name to it }
            }.toMap()
            return if (bent.isEmpty()) inner else SmoothNeighbours(inner, offset, bent, tolerance, body.looseness)
        }

        /** How near its curve's ends, as a share of the curve, an edge ends for its curve's ends to be its corners. */
        private const val WHOLE = 1e-9
        private const val CORNER = 3
        private const val CROSSING_STEPS = 12
    }
}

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
    fun carried(offset: OffsetMove): Surface? = sides.fold(laid.spline as BSplineSurface?) { carrying, side ->
        carrying?.let { side.carried(it, offset::distanceOf) }
    }?.let(laid.surfaceOf)

    /** A B-spline [spline], [paramsOf] its parameters of a point of the face, and [surfaceOf] the face's surface it is the base of. */
    class Laid(val spline: BSplineSurface, val paramsOf: (Vec3) -> Vec2, val surfaceOf: (BSplineSurface) -> Surface)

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
        private val others = face.edges.filter { it !in edges }

        /** Where the middles of the face's other edges lie: the side of a cut the face keeps. */
        private val inside = others.map { laid.paramsOf(it.midpoint) }

        private val params = laid.spline.seamed(edges.flatMap { samples(it) }.map(laid.paramsOf), inside, ON_SIDE)

        /** The face's other edges, but at their ends, which may be the side's, each edge's points in a run of their own. */
        private val staying = others.map { other -> samples(other).drop(1).dropLast(1).map(laid.paramsOf) }

        /** The face's edges that the side does not meet, which stay where they are: a bend fades out short of them. */
        private val apart = edges.flatMap { listOf(it.startVertex, it.endVertex) }.toSet().let { ends ->
            face.edges.filter { it.startVertex !in ends && it.endVertex !in ends }
                .flatMap { other -> (0..FEW).map { other.curve.point(other.start + (other.end - other.start) * it / FEW) } }
                .map(laid.paramsOf)
        }

        /** Each edge's points fitted to, with the moved face beside it there and how loose the edge lies. */
        private val within = along.zip(loose).flatMap { (pair, by) ->
            samples(pair.first, SAMPLES shl DENSER).map { Triple(it, pair.second, by) }
        }
        private val withinParams = within.map { laid.paramsOf(it.first) }
        private val normals = within.map { (p, moved, _) -> moved.normalAt(p) }

        /** The faces moved beside the side, each once: how far each goes is what a carried side is kept by. */
        private val moved = along.map { it.second }.distinct()

        /** The side read on the face's own B-spline, the first carried along: every move begins from it. */
        private val first by lazy { cutOf(laid.spline) }

        /** The face's surface as it was, before any side of it was carried: what each side's move is measured from. */
        private val was by lazy { laid.surfaceOf(laid.spline) }

        /** [whole] carried along the side as each face moved beside it goes as far as [distanceOf] says; null where it cannot be. */
        fun carried(whole: BSplineSurface, distanceOf: (Face) -> Double): BSplineSurface? =
            (if (whole === laid.spline) first else cutOf(whole))?.carried(moved.map(distanceOf))

        /** [whole] cut where the side runs inside it, made ready to be carried along the side the edges then are. */
        private fun cutOf(whole: BSplineSurface): Cut? = whole.cutAt(params, inside, ON_SIDE)?.let { (surface, side) -> Cut(surface, side) }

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

            // The side's own points go as the edges' do: a file's edge that lies off its faces stays as near.
            private val gaps = sides.zip(within) { uv, (p, _, by) -> gapAt(uv, p, by) }

            private fun gapAt(uv: Vec2, p: Vec3, loose: Double): Double = was.point(uv).distanceTo(p) + tolerance.linear + loose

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
             * The side fitted to the edges' points each gone along its moved face's normal as far as that face goes
             * ([distances], one for each of [moved]), and its net made finer along it where it misses them, until it
             * follows them as near as the edges lay to their faces. Each edge's curve run on past its ends, as far as the
             * face's surface runs on with it and no further than the face's next edge along the side, goes too, as the
             * edge carried does there ([runOnPoints]): a corner that slides along it past its end lies on both.
             */
            fun carried(distances: List<Double>): BSplineSurface? {
                val bits = distances.map(Double::toRawBits)
                lately.firstOrNull { it.first == bits }?.let { return it.second }
                return carriedAnew(distances).also { made -> lately = (listOf(bits to made) + lately).take(KEPT_CARRIED) }
            }

            /** The sides carried lately, each with how far as its bits, newest first: a move asks the same distances again. */
            @kotlin.concurrent.Volatile
            private var lately: List<Pair<List<Long>, BSplineSurface?>> = emptyList()

            private fun carriedAnew(distances: List<Double>): BSplineSurface? {
                MoveWork.sidesCarried++
                val distanceOf = moved.zip(distances).toMap()
                val past = along.zip(loose).flatMap { (pair, by) ->
                    val (edge, beside) = pair
                    runOnPoints(edge.curve, distanceOf.getValue(beside), SAMPLES).filter { p ->
                        was.point(was.parameters(p)).distanceTo(p) <= tolerance.linear &&
                            side.along(laid.paramsOf(p)).let { t -> (held + spans).none { t in it } }
                    }.map { Triple(it, beside, by) }
                }
                val pastSides = past.map { surface.onSide(side, laid.paramsOf(it.first)) }
                val points = within.map { it.first } + past.map { it.first }
                val feet = sides + pastSides
                val gapsAll = gaps + pastSides.zip(past) { uv, (p, _, by) -> gapAt(uv, p, by) }
                val goes = within.indices.map { normals[it] * distanceOf.getValue(within[it].second) } +
                    past.map { (p, beside, _) -> beside.normalAt(p) * distanceOf.getValue(beside) }
                val moves = feet.zip(goes) { uv, by -> side.along(uv) to by - gone(uv) } + stays
                val misses = { made: BSplineSurface ->
                    val carried = laid.surfaceOf(made)
                    feet.indices.filter { carried.point(feet[it]).distanceTo(points[it] + goes[it]) > gapsAll[it] }
                }
                return generateSequence(emptyList<Double>() to carrying.carried(moves)) { (knots, made) ->
                    val missed = made?.let(misses)?.takeIf { it.isNotEmpty() } ?: return@generateSequence null
                    val pieces = alongKnots(made, side).distinct().zipWithNext()
                    val more = missed.map { side.along(feet[it]) }
                        .mapNotNull { t -> pieces.firstOrNull { (a, b) -> t >= a && t <= b } }
                        .distinct().map { (a, b) -> (a + b) / 2 }
                    (knots + more).let { all -> all to carrying.carried(moves, knots = all) }
                }.take(FINER + 1).last().second?.takeIf { misses(it).isEmpty() }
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
            val paramsOf = along.associate { (pair, _) ->
                pair.first to laid.spline.seamed(samples(pair.first).map(laid.paramsOf), inside, ON_SIDE)
            }
            val onOne = { line: List<Pair<Pair<Edge, Face>, Double>> ->
                laid.spline.oneLine(line.flatMap { paramsOf.getValue(it.first.first) }, ON_SIDE)
            }
            return along.fold(emptyList()) { lines, edge ->
                val at = lines.indexOfFirst { line -> onOne(line + edge) }
                if (at < 0) lines + listOf(listOf(edge)) else lines.mapIndexed { i, line -> if (i == at) line + edge else line }
            }
        }

        /** [face]'s surface written as a B-spline, with its parameters and the way back to a surface of its kind. */
        private fun laidOf(face: Face): Laid? = when (val surface = face.surface) {
            is BSplineSurface -> Laid(surface, surface::parameters) { it }
            is OffsetSurface -> Laid(surface.base, surface::parameters) { OffsetSurface(it, surface.distance) }
            is Cone -> heights(face) { surface.parameters(it).y }.let { (from, to) ->
                surface.written(face.edges.first().midpoint, from, to).let { Laid(it, it::parameters) { s -> s } }
            }
            is Cylinder -> heights(face) { surface.parameters(it).y }.let { (from, to) ->
                surface.written(face.edges.first().midpoint, from, to, outward = true).let { Laid(it, it::parameters) { s -> s } }
            }
            // A torus is written whole, its seams away from the face: the edge carried runs round it, and it is cut there.
            is Torus -> surface.written(face.edges.first().midpoint, outward = true).let { Laid(it, it::parameters) { s -> s } }
            else -> null
        }

        /** The lowest and highest of [height] over [face]'s edges. */
        private fun heights(face: Face, height: (Vec3) -> Double): Pair<Double, Double> =
            face.edges.flatMap { samples(it) }.map(height).let { it.min() to it.max() }

        /** Whether [uv] lies on [side] of [surface], within [ON_SIDE] of its span across. */
        private fun onSide(surface: BSplineSurface, side: Side, uv: Vec2): Boolean =
            (if (side == Side.START_U || side == Side.END_U) surface.spanU else surface.spanV).let { span ->
                abs(side.across(uv) - side.across(surface.onSide(side, uv))) <= ON_SIDE * (span.endInclusive - span.start)
            }

        /** The knots of [surface] along [side]. */
        private fun alongKnots(surface: BSplineSurface, side: Side): List<Double> =
            if (side == Side.START_U || side == Side.END_U) surface.knotsV else surface.knotsU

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
