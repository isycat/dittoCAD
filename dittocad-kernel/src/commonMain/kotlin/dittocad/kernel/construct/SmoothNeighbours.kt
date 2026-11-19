package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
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
import dittocad.kernel.geometry.carriedAt
import dittocad.kernel.geometry.cutAt
import dittocad.kernel.geometry.followed
import dittocad.kernel.geometry.onSide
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
            val carrier = Carrier(offset, tolerance, body.looseness)
            val bent = besides.mapNotNull { (face, along) -> carrier.carried(face, along)?.let { face.name to it } }.toMap()
            return if (bent.isEmpty()) inner else SmoothNeighbours(inner, offset, bent, tolerance, body.looseness)
        }

        /** How near its curve's ends, as a share of the curve, an edge ends for its curve's ends to be its corners. */
        private const val WHOLE = 1e-9
        private const val CORNER = 3
        private const val CROSSING_STEPS = 12
    }

    /** How a face beside one [offset] moves is carried along their edge, within [tolerance] and as [loose] as a file's edges lie. */
    private class Carrier(private val offset: OffsetMove, private val tolerance: Tolerance, private val loose: Map<Edge, Double>) {
        /** [face]'s surface carried along each of [along], an edge with the face moved beside it; null where it cannot be. */
        fun carried(face: Face, along: List<Pair<Edge, Face>>): Surface? = when (val surface = face.surface) {
            is BSplineSurface -> carried(Laid(surface, surface::parameters) { it }, face, along)
            is OffsetSurface ->
                carried(
                    Laid(surface.base, surface::parameters) {
                        OffsetSurface(it, surface.distance)
                    },
                    face,
                    along,
                )
                    ?.let { OffsetSurface(it, surface.distance) }
            is Cone -> heights(face) { surface.parameters(it).y }.let { (from, to) ->
                surface.written(face.edges.first().midpoint, from, to).let {
                    carried(Laid(it, it::parameters) { s -> s }, face, along)
                }
            }
            is Cylinder -> heights(face) { surface.parameters(it).y }.let { (from, to) ->
                surface.written(face.edges.first().midpoint, from, to, outward = true)
                    .let { carried(Laid(it, it::parameters) { s -> s }, face, along) }
            }
            // A torus is written whole, its seams away from the face: the edge carried runs round it, and it is cut there.
            is Torus -> surface.written(face.edges.first().midpoint, outward = true)
                .let { carried(Laid(it, it::parameters) { s -> s }, face, along) }
            else -> null
        }

        /** A B-spline [spline], [paramsOf] its parameters of a point of the face, and [surfaceOf] the face's surface it is the base of. */
        private class Laid(val spline: BSplineSurface, val paramsOf: (Vec3) -> Vec2, val surfaceOf: (BSplineSurface) -> Surface)

        /**
         * How far across [side] of [surface] the bend along [edge] may fade out: [STRIP] of the way to the nearest of
         * [face]'s edges that [edge] does not meet, which stay where they are, or of the surface across where there is
         * none.
         */
        private fun strip(laid: Laid, face: Face, edge: Edge, surface: BSplineSurface, side: Side): Double {
            val across = (
                if (side == Side.START_U ||
                    side == Side.END_U
                ) {
                    surface.spanU
                } else {
                    surface.spanV
                }
                ).let { it.endInclusive - it.start }
            val ends = setOf(edge.startVertex, edge.endVertex)
            val apart = face.edges.filter { it.startVertex !in ends && it.endVertex !in ends }
                .flatMap { other -> (0..FEW).map { other.curve.point(other.start + (other.end - other.start) * it / FEW) } }
                .map(laid.paramsOf).filter { !onSide(surface, side, it) }
                .minOfOrNull { uv -> abs(side.across(uv) - side.across(surface.onSide(side, uv))) }
            return minOf(apart ?: across, across) * STRIP
        }

        /** The lowest and highest of [height] over [face]'s edges. */
        private fun heights(face: Face, height: (Vec3) -> Double): Pair<Double, Double> =
            face.edges.flatMap(::samples).map(height).let { it.min() to it.max() }

        /**
         * [laid]'s B-spline carried along each of [along], cut where an edge runs inside it to the part on [face]'s
         * side, where the middles of its other edges lie, and made finer along a side until its points there follow the
         * moved face as near as the edge lay to it. Null where an edge runs along no line of its parameters, or it
         * cannot be made to follow.
         */
        private fun carried(laid: Laid, face: Face, along: List<Pair<Edge, Face>>): BSplineSurface? =
            along.fold(laid.spline as BSplineSurface?) { carrying, (edge, moved) ->
                carrying?.let { whole ->
                    val inside = face.edges.filter { it !== edge }.map { laid.paramsOf(it.midpoint) }
                    val (surface, side) = whole.cutAt(samples(edge).map(laid.paramsOf), inside, ON_SIDE) ?: return null
                    // The face's other edges along the same side stay where they are, but at their ends, which may be the edge's.
                    val staying = face.edges.filter { it !== edge }.flatMap { samples(it).drop(1).dropLast(1) }.map(laid.paramsOf)
                        .filter { onSide(surface, side, it) }.map { side.along(it) to Vec3.ZERO }
                    val strip = strip(laid, face, edge, surface, side)
                    // The side is fitted to the edge's points, and its net made finer along it where it misses them, until
                    // it follows them as near as the edge lay to its faces.
                    // The edge's curve run on past its ends, as far as the face's surface runs on with it, goes too, as the
                    // edge carried does there ([runOnPoints]): a corner that slides along it past its end lies on both.
                    val within = samples(edge, SAMPLES shl DENSER)
                    val past = runOnPoints(edge.curve, offset.distanceOf(moved), SAMPLES).filter { p ->
                        laid.surfaceOf(surface).let { it.point(it.parameters(p)).distanceTo(p) <= tolerance.linear }
                    }
                    val points = within + past
                    val sides = points.map { surface.onSide(side, laid.paramsOf(it)) }
                    // The side's own points go as the edge's do: a file's edge that lies off its faces stays as near.
                    val gaps = sides.zip(points) { uv, p ->
                        laid.surfaceOf(surface).point(uv).distanceTo(p) + tolerance.linear + (loose[edge] ?: 0.0)
                    }
                    val goes = points.map { p -> moved.normalAt(p) * offset.distanceOf(moved) }
                    val moves = sides.zip(goes) { uv, by -> side.along(uv) to by } + staying
                    val misses = { made: BSplineSurface ->
                        sides.indices.filter { laid.surfaceOf(made).point(sides[it]).distanceTo(points[it] + goes[it]) > gaps[it] }
                    }
                    generateSequence(emptyList<Double>() to surface.carriedAt(side, moves, strip, knots = emptyList())) { (knots, made) ->
                        val missed = made?.let(misses)?.takeIf { it.isNotEmpty() } ?: return@generateSequence null
                        val pieces = alongKnots(made, side).distinct().zipWithNext()
                        val more = missed.map { side.along(sides[it]) }
                            .mapNotNull { t -> pieces.firstOrNull { (a, b) -> t >= a && t <= b } }
                            .distinct().map { (a, b) -> (a + b) / 2 }
                        (knots + more).let { all -> all to surface.carriedAt(side, moves, strip, knots = all) }
                    }.take(FINER + 1).last().second?.takeIf { misses(it).isEmpty() }
                }
            }

        private companion object {
            /** Whether [uv] lies on [side] of [surface], within [ON_SIDE] of its span across. */
            fun onSide(surface: BSplineSurface, side: Side, uv: Vec2): Boolean =
                (if (side == Side.START_U || side == Side.END_U) surface.spanU else surface.spanV).let { span ->
                    abs(side.across(uv) - side.across(surface.onSide(side, uv))) <= ON_SIDE * (span.endInclusive - span.start)
                }

            /** How near a line of a surface's parameters, as a share of their span, an edge along it lies. */
            const val ON_SIDE = 1e-3

            /** How many pieces of an edge the face's other edges are read at, to keep a bend short of them. */
            const val FEW = 8

            /** How much of the way to the face's nearest edge it does not meet a carried side's bend fades over. */
            const val STRIP = 0.5

            /** How many times a carried side's net is made finer along it, where it misses the edge, before it is given up. */
            const val FINER = 8

            /** How many times as many points as [SAMPLES] an edge's carried side is fitted to and checked at, as a power of two. */
            const val DENSER = 3

            /** The knots of [surface] along [side]. */
            fun alongKnots(surface: BSplineSurface, side: Side): List<Double> =
                if (side == Side.START_U || side == Side.END_U) surface.knotsV else surface.knotsU
        }
    }
}

/** Points along [edge], [count] pieces of it apart. */
private fun samples(edge: Edge, count: Int = SAMPLES): List<Vec3> =
    (0..count).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / count) }

/** How many points along an edge its carried side is fitted to, and an edge kept beside it is checked at. */
private const val SAMPLES = 48
