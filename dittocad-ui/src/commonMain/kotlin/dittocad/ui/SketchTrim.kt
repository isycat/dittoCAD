package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.SplineCrossings
import dittocad.kernel.geometry.between
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.EquationCurve
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchCut
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.document.linePieces
import dittocad.model.document.withPieces
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.splineOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The piece of [curve] a trim at [at] takes away, as [solved] has the sketch: the stretch around [at] between the
 * nearest places either side where another curve crosses it or a point of the sketch lies on it, else its ends. A
 * curve nothing crosses goes whole. Null where the curve is not there.
 */
fun trimPiece(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId, at: Vec2): TrimPiece? {
    val shape = sketch.curvesById[curve]?.let { Shape.of(it, solved) } ?: return null
    val cuts = (crossings(sketch, solved, curve, shape) + pointsOn(sketch, solved, curve, shape)).filter { it.place in shape.inside }
    val place = shape.placeOf(at)
    val before = cuts.filter { it.place < place }.maxByOrNull { it.place }
    val after = cuts.filter { it.place > place }.minByOrNull { it.place }
    return when (shape) {
        // Round a whole circle, the pieces either side wrap round: the nearest cut back is the last one round.
        is Shape.Round -> if (cuts.size < 2) {
            TrimPiece(curve, null, null)
        } else {
            TrimPiece(curve, before ?: cuts.maxBy { it.place }, after ?: cuts.minBy { it.place })
        }
        else -> TrimPiece(curve, before, after)
    }
}

/**
 * What a trim takes from [curve]: from the cut [from] to the cut [to], along the curve's way; with neither, all of it.
 * An end missing is the curve's own end.
 */
class TrimPiece(val curve: SketchCurveId, val from: Cut?, val to: Cut?)

/** A place along a curve where it is cut: how far along, and what cuts it there, a curve or a point. */
class Cut(val place: Double, val at: Vec2, val by: SketchCurveId?, val point: SketchPointId?)

/** The points the piece a trim takes runs through, to show it before it goes. */
fun trimmedPoints(sketch: SketchDefinition, solved: SolvedSketch, piece: TrimPiece): List<Vec2> {
    val shape = sketch.curvesById[piece.curve]?.let { Shape.of(it, solved) } ?: return emptyList()
    val from = piece.from?.place ?: shape.inside.start
    val to = piece.to?.place ?: shape.inside.endInclusive
    val span = if (to >= from) to - from else to - from + shape.inside.endInclusive
    return (0..STEPS).map { shape.pointAt(from + span * it / STEPS) }
}

/**
 * [this] sketch with [piece] trimmed away: the curve replaced by what is left of it on either side, ending where it
 * was cut, at the point there or a new one held on the curve that cut it; its constraints kept on what is left where
 * they still mean the same, and points nothing uses any more taken out.
 */
fun SketchDefinition.trimmed(solved: SolvedSketch, piece: TrimPiece): SketchDefinition {
    val curve = curvesById[piece.curve] ?: return this
    val shape = Shape.of(curve, solved) ?: return this
    if (piece.from == null && piece.to == null) return without(listOf(SketchItem.Curve(curve.id))).withoutUnused()
    val (withFrom, fromPoint) = endAt(piece.from)
    val (withTo, toPoint) = withFrom.endAt(piece.to)
    val (left, pieces) = when (curve) {
        is SketchCurve.Line -> withTo.linePieces(curve, fromPoint, toPoint)
        is SketchCurve.Arc -> withTo.arcs(curve, listOf(curve.start to fromPoint, toPoint to curve.end))
        is SketchCurve.Circle -> withTo.arcs(curve, listOf(toPoint to fromPoint))
        is SketchCurve.Spline -> (shape as Shape.Bent).spline.let { whole ->
            withTo.splines(
                curve,
                listOfNotNull(
                    fromPoint?.let { Triple(curve.start, it, whole.from to checkNotNull(piece.from).place) },
                    toPoint?.let { Triple(it, curve.end, checkNotNull(piece.to).place to whole.to) },
                ),
                whole,
            )
        }
        // A curve a formula draws has no shape to trim yet: Shape.of has none for it, so it never comes here.
        is EquationCurve -> return this
    }
    return left.withPieces(curve, pieces, SketchCut.TRIM) { id ->
        solved.geometry.points[id]?.let { onPiece(shape.placeOf(it), shape, piece, pieces) }
    }.withoutUnused()
}

/** The point a trimmed curve now ends at, at [cut]: the point there, or a new one held on the curve that cut it. */
private fun SketchDefinition.endAt(cut: Cut?): Pair<SketchDefinition, SketchPointId?> {
    if (cut == null) return this to null
    cut.point?.let { return this to it }
    val (next, point) = addingPoint(cut.at.x, cut.at.y)
    return (cut.by?.let { next.constrained(SketchConstraint.OnCurve(point, it)) } ?: next) to point
}

/**
 * The pieces of [spline], as solved [shape], from the first to the second point of each of [ends] over the stretch of
 * the shape its third gives: of a spline whose shape is an edge's or an offset's, that stretch of it, as a [piece]; of
 * any other, a spline of that stretch's own shape.
 */
internal fun SketchDefinition.splines(
    spline: SketchCurve.Spline,
    ends: List<Triple<SketchPointId, SketchPointId, Pair<Double, Double>>>,
    shape: BSplineCurve,
): Pair<SketchDefinition, List<SketchCurveId>> {
    val derived = constraints.any {
        (it is SketchConstraint.UsesEdge && it.curve == spline.id) ||
            (it is SketchConstraint.Offset && it.curve == spline.id)
    }
    return ends.fold(this to emptyList()) { (sketch, made), (a, b, stretch) ->
        val cut = shape.between(stretch.first, stretch.second)
        sketch.addingCurve { id ->
            splineOf(id, a, b, cut, spline.construction).let { if (derived) it.copy(piece = stretch.toList()) else it }
        }.let { (next, id) -> next to made + id }
    }
}

/** Arcs of [round]'s circle counterclockwise between each pair of [ends] given both ends, construction where it is. */
internal fun SketchDefinition.arcs(
    round: SketchCurve.Round,
    ends: List<Pair<SketchPointId?, SketchPointId?>>,
): Pair<SketchDefinition, List<SketchCurveId>> = ends.mapNotNull { (a, b) -> if (a != null && b != null) a to b else null }
    .fold(this to emptyList()) { (sketch, made), (a, b) ->
        sketch.addingCurve { SketchCurve.Arc(it, round.centre, a, b, round.radius, round.construction) }
            .let { (next, id) -> next to made + id }
    }

/** Which of [pieces], kept either side of the [piece] taken from [shape], lies at [place] along it; null in the piece taken. */
private fun onPiece(place: Double, shape: Shape, piece: TrimPiece, pieces: List<SketchCurveId>): SketchCurveId? {
    val from = piece.from?.place
    val to = piece.to?.place
    return when (shape) {
        // Round a circle the piece taken runs counterclockwise from one cut to the other, past where it starts or not.
        is Shape.Round -> pieces.singleOrNull()?.takeIf {
            from != null && to != null && !(if (from < to) place > from && place < to else place > from || place < to)
        }
        else -> when {
            from != null && place <= from -> pieces.firstOrNull()
            to != null && place >= to -> pieces.lastOrNull()
            else -> null
        }
    }
}

/** The sketch without the points no curve uses any more, and the constraints on them. */
internal fun SketchDefinition.withoutUnused(): SketchDefinition {
    val used = curves.flatMap(SketchCurve::points).toSet() + texts.map { it.anchor }
    return without(points.filter { it.id !in used }.map { SketchItem.Point(it.id) })
}

/** Where every other curve of [sketch] crosses [shape], the curve [curve]. */
private fun crossings(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId, shape: Shape): List<Cut> =
    sketch.curves.filter { it.id != curve }.flatMap { other ->
        val them = Shape.of(other, solved) ?: return@flatMap emptyList()
        shape.meetings(them).filter { them.placeOf(it) in them.inside && them.near(it) }.map { Cut(shape.placeOf(it), it, other.id, null) }
    }

/** Where the points of [sketch] that lie on [shape], the curve [curve], other than its own ends, are along it. */
private fun pointsOn(sketch: SketchDefinition, solved: SolvedSketch, curve: SketchCurveId, shape: Shape): List<Cut> {
    val own = sketch.curvesById[curve]?.points.orEmpty().toSet()
    return solved.geometry.points.filter { (id, point) -> id !in own && shape.near(point) }
        .map { (id, point) -> Cut(shape.placeOf(point), point, null, id) }
}

/** A curve as the trim measures it: a place along it for each of its points, from where it starts. */
internal sealed interface Shape {
    /** The places along it strictly inside its ends, where a cut can be. */
    val inside: ClosedFloatingPointRange<Double>

    fun placeOf(point: Vec2): Double

    fun pointAt(place: Double): Vec2

    /** Whether [point] lies on it, within a millionth of its size. */
    fun near(point: Vec2): Boolean

    /** Where it and [other] meet, on their whole lines and circles. */
    fun meetings(other: Shape): List<Vec2>

    /** A line from [a] to [b], a place along it the share of the way. */
    class Straight(val a: Vec2, val b: Vec2) : Shape {
        private val way = b - a
        private val length = sqrt(way dot way)
        override val inside = EDGE..(1 - EDGE)

        override fun placeOf(point: Vec2) = ((point - a) dot way) / (way dot way)

        override fun pointAt(place: Double) = a + way * place

        override fun near(point: Vec2): Boolean {
            val place = placeOf(point)
            return place in 0.0..1.0 && (pointAt(place) - point).let { sqrt(it dot it) } <= length * NEAR
        }

        override fun meetings(other: Shape): List<Vec2> = when (other) {
            is Straight -> {
                val across = way.x * other.way.y - way.y * other.way.x
                val from = other.a - a
                if (across == 0.0) emptyList() else listOf(pointAt((from.x * other.way.y - from.y * other.way.x) / across))
            }
            is Turning, is Bent -> other.meetings(this)
        }
    }

    /** An arc or a circle round [centre] of [radius], a place along it the angle turned counterclockwise from [start]. */
    open class Turning(val centre: Vec2, val radius: Double, val start: Double, val sweep: Double) : Shape {
        override val inside = (sweep * EDGE)..(sweep * (1 - EDGE))

        override fun placeOf(point: Vec2) = ((atan2(point.y - centre.y, point.x - centre.x) - start) % TURN + TURN) % TURN

        override fun pointAt(place: Double) = centre + Vec2(cos(start + place), sin(start + place)) * radius

        override fun near(point: Vec2) =
            placeOf(point) <= sweep && kotlin.math.abs(sqrt((point - centre) dot (point - centre)) - radius) <= radius * NEAR

        override fun meetings(other: Shape): List<Vec2> = when (other) {
            is Straight -> {
                // Where the line a + t(b - a) is radius from the centre: a quadratic in t.
                val way = other.b - other.a
                val from = other.a - centre
                val (qa, qb, qc) = Triple(way dot way, 2 * (from dot way), (from dot from) - radius * radius)
                val discriminant = qb * qb - 4 * qa * qc
                if (qa == 0.0 || discriminant < 0) {
                    emptyList()
                } else {
                    listOf(-1.0, 1.0).map { (-qb + it * sqrt(discriminant)) / (2 * qa) }.distinct().map { other.a + way * it }
                }
            }
            is Bent -> other.meetings(this)
            is Turning -> {
                val between = other.centre - centre
                val distance = sqrt(between dot between)
                if (distance == 0.0 || distance > radius + other.radius || distance < kotlin.math.abs(radius - other.radius)) {
                    emptyList()
                } else {
                    // Along the line of centres to the chord the circles share, then either way along it.
                    val along = (distance * distance + radius * radius - other.radius * other.radius) / (2 * distance)
                    val half = sqrt((radius * radius - along * along).coerceAtLeast(0.0))
                    val unit = between * (1 / distance)
                    val middle = centre + unit * along
                    listOf(middle + Vec2(-unit.y, unit.x) * half, middle - Vec2(-unit.y, unit.x) * half).distinct()
                }
            }
        }
    }

    /** A spline as [spline] has it in the sketch's plane, a place along it its own parameter. */
    class Bent(val spline: BSplineCurve) : Shape {
        private val range = spline.to - spline.from
        private val size = spline.points.maxOf { p -> spline.points.maxOf { it.distanceTo(p) } }
        override val inside = (spline.from + range * EDGE)..(spline.to - range * EDGE)

        override fun placeOf(point: Vec2) = spline.parameter(Vec3(point.x, point.y, 0.0))

        override fun pointAt(place: Double) = spline.point(place).let { Vec2(it.x, it.y) }

        override fun near(point: Vec2) = pointAt(placeOf(point)).distanceTo(point) <= size * NEAR

        override fun meetings(other: Shape): List<Vec2> = when (other) {
            is Straight -> SplineCrossings.withLine(spline, other.a, other.b)
            is Turning -> SplineCrossings.withCircle(spline, other.centre, other.radius)
            is Bent -> SplineCrossings.of(spline, other.spline)
        }
    }

    /** A whole circle: round from where it starts, back to where it started. */
    class Round(centre: Vec2, radius: Double) : Turning(centre, radius, 0.0, TURN) {
        override val inside = 0.0..TURN
    }

    companion object {
        fun of(curve: SketchCurve, solved: SolvedSketch): Shape? {
            val points = solved.geometry.points
            return when (curve) {
                is SketchCurve.Line -> points[curve.start]?.let { a -> points[curve.end]?.let { b -> Straight(a, b) } }
                is SketchCurve.Circle -> points[curve.centre]?.let { centre ->
                    solved.geometry.radii[curve.id]?.let { Round(centre, it) }
                }
                is SketchCurve.Arc -> listOf(curve.centre, curve.start, curve.end).map(points::get).takeIf { null !in it }?.let { found ->
                    val (centre, start, end) = found.filterNotNull()
                    val from = atan2(start.y - centre.y, start.x - centre.x)
                    val to = atan2(end.y - centre.y, end.x - centre.x)
                    val sweep = ((to - from) % TURN + TURN) % TURN
                    Turning(centre, solved.geometry.radii[curve.id] ?: curve.radius, from, if (sweep == 0.0) TURN else sweep)
                }
                is SketchCurve.Spline -> solved.geometry.splines[curve.id]?.let { Bent(it) }
                is EquationCurve -> null
            }
        }
    }
}

private const val TURN = 2 * PI

// A cut this near a curve's end, as a share of it, is its end; a point this near it, as a share of its size, is on it.
private const val EDGE = 1e-6
private const val NEAR = 1e-6

/** [place], or exactly half of the way where it is the middle of a line but for rounding. */
internal fun Shape.halfway(place: Double): Double = if (this is Shape.Straight && abs(place + place - 1.0) <= NEAR) 1.0 / 2 else place

// How finely the piece a trim would take is shown.
private const val STEPS = 48

/** A drag with the trim tool, come to [last] on the screen, having trimmed [trimmed] pieces; [moved] once it has moved. */
data class TrimSweep(val last: Offset, val trimmed: Int = 0, val moved: Boolean = false)

/** Said when a drag with the trim tool crosses no curve. */
val NOTHING_SWEPT: String get() = Language.spoken.nothingTrimmedDragAcrossTheCurves()

/** Why a click with the trim tool at [at] trimmed nothing, and what to do instead. */
fun noCurveToTrim(at: Vec3) = Problem(
    Language.spoken.trimTakesAwayThePieceOf(),
    at = listOf(at),
    remedy = Language.spoken.clickACurveOrDragAcross(),
)
