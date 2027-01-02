package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/** A point's identity within its sketch: assigned once, never reused. The sketch's origin is [ORIGIN]. */
@Serializable
@JvmInline
value class SketchPointId(val value: String) {
    override fun toString(): String = value

    companion object {
        /** The sketch's own origin, which every sketch has and which stays where it is. */
        val ORIGIN = SketchPointId("O")
    }
}

/**
 * A face of the part by the name its feature gave it, as `F1.top`: it keeps that name through every edit, however the
 * features after it split or trim it, so what refers to it follows it.
 */
@Serializable
@JvmInline
value class FaceReference(val value: String) {
    override fun toString(): String = value
}

/** A curve's identity within its sketch: assigned once, never reused. */
@Serializable
@JvmInline
value class SketchCurveId(val value: String) {
    override fun toString(): String = value
}

/**
 * A point of a sketch where it was last placed or solved, in millimetres in the sketch's own axes: where solving starts,
 * so a sketch solves to the shape nearest what was drawn. Its place is the solver's to change, not a size the user set.
 * A flat point, drawn on the sketch's plane, has no [z]: nothing can lift it off. A free point, drawn in 3D, has one,
 * how far off the plane it is; it is held on anything else by links. Only a deliberate act of the person turns one into
 * the other, never solving or dragging (decision 3, 2026-11-30).
 */
@Serializable
data class SketchPoint(val id: SketchPointId, val x: Double, val y: Double, val z: Double? = null) {
    /** Whether it is free, off the sketch's plane, rather than flat on it. */
    val free: Boolean get() = z != null
}

/**
 * A curve of a sketch, by the points it is drawn through. A [construction] curve guides the drawing, constrained and
 * constraining as any other, but bounds no region and is drawn dashed. What every curve answers, whatever its kind, is
 * asked of it here, so code that handles curves in general never names a kind.
 */
@Serializable
sealed interface SketchCurve {
    val id: SketchCurveId
    val construction: Boolean

    /** The points the curve is drawn through, each once. */
    val points: List<SketchPointId>

    /** Where the curve starts and where it ends; a closed curve has neither. */
    val ends: List<SketchPointId>

    /** The point the curve runs round, where it runs round one. */
    val centre: SketchPointId? get() = null

    /** [this] curve made a construction curve, or a curve that bounds regions again. */
    fun asConstruction(construction: Boolean): SketchCurve

    /** The same curve as [id], drawn through the points [point] gives for its own. */
    fun through(id: SketchCurveId = this.id, point: (SketchPointId) -> SketchPointId): SketchCurve

    /** The same curve seen in a mirror, through the points [point] gives for its own: its turning reversed. */
    fun mirrored(id: SketchCurveId, point: (SketchPointId) -> SketchPointId): SketchCurve = through(id, point)

    /** Parameter names the curve's own expressions read; a curve drawn through its points alone reads none. */
    val namesRead: Set<String> get() = emptySet()

    /**
     * The curve with every expression that reads parameter [from] reading [to]; null where [to] would be hidden from
     * it, as by a variable of its own of that name.
     */
    fun renamed(from: String, to: String): SketchCurve? = this

    /** The same curve at [radius], where it has one; a curve without a radius stays as it is. */
    fun withRadius(radius: Double): SketchCurve = this

    /** A circle or an arc: a curve round [centre] at [radius], where it was last placed or solved. */
    sealed interface Round : SketchCurve {
        override val centre: SketchPointId
        val radius: Double

        override fun withRadius(radius: Double): Round
    }

    @Serializable
    @SerialName("line")
    data class Line(
        override val id: SketchCurveId,
        val start: SketchPointId,
        val end: SketchPointId,
        override val construction: Boolean = false,
    ) : SketchCurve {
        override val points: List<SketchPointId> get() = listOf(start, end)
        override val ends: List<SketchPointId> get() = listOf(start, end)

        override fun asConstruction(construction: Boolean) = copy(construction = construction)

        override fun through(id: SketchCurveId, point: (SketchPointId) -> SketchPointId) =
            copy(id = id, start = point(start), end = point(end))
    }

    /** A circle around [centre]; [radius] is where it was last placed or solved, as a point's place is. */
    @Serializable
    @SerialName("circle")
    data class Circle(
        override val id: SketchCurveId,
        override val centre: SketchPointId,
        override val radius: Double,
        override val construction: Boolean = false,
    ) : Round {
        override val points: List<SketchPointId> get() = listOf(centre)
        override val ends: List<SketchPointId> get() = emptyList()

        override fun asConstruction(construction: Boolean) = copy(construction = construction)

        override fun through(id: SketchCurveId, point: (SketchPointId) -> SketchPointId) = copy(id = id, centre = point(centre))

        override fun withRadius(radius: Double) = copy(radius = radius)
    }

    /** An arc around [centre], counterclockwise from [start] to [end], both on the circle of [radius]. */
    @Serializable
    @SerialName("arc")
    data class Arc(
        override val id: SketchCurveId,
        override val centre: SketchPointId,
        val start: SketchPointId,
        val end: SketchPointId,
        override val radius: Double,
        override val construction: Boolean = false,
    ) : Round {
        override val points: List<SketchPointId> get() = listOf(centre, start, end)
        override val ends: List<SketchPointId> get() = listOf(start, end)

        override fun asConstruction(construction: Boolean) = copy(construction = construction)

        override fun through(id: SketchCurveId, point: (SketchPointId) -> SketchPointId) =
            copy(id = id, centre = point(centre), start = point(start), end = point(end))

        // Counterclockwise from start to end, seen in a mirror, runs from the mirrored end to the mirrored start.
        override fun mirrored(id: SketchCurveId, point: (SketchPointId) -> SketchPointId) =
            copy(id = id, centre = point(centre), start = point(end), end = point(start))

        override fun withRadius(radius: Double) = copy(radius = radius)
    }

    /**
     * A B-spline of a shape of its own, from [start] to [end]: of [degree], over [knots], through the control points
     * [controls], each an x and a y in the sketch's plane as it was last placed or solved, the first at [start] and the
     * last at [end], weighed by [weights] where it is rational. A curve taken from an edge of the model that is neither
     * straight nor a circle square to the sketch: held on the edge while it uses it, else moved whole, its ends as far
     * apart as they are. Where its shape is an edge's or an offset's, [piece] is the stretch of that shape it runs
     * along, from and to by the shape's own parameters, where it does not run the whole of it, as once trimmed.
     */
    @Serializable
    @SerialName("spline")
    data class Spline(
        override val id: SketchCurveId,
        val start: SketchPointId,
        val end: SketchPointId,
        val degree: Int,
        val knots: List<Double>,
        val controls: List<List<Double>>,
        val weights: List<Double>? = null,
        override val construction: Boolean = false,
        val piece: List<Double>? = null,
    ) : SketchCurve {
        override val points: List<SketchPointId> get() = listOf(start, end)
        override val ends: List<SketchPointId> get() = listOf(start, end)

        override fun asConstruction(construction: Boolean) = copy(construction = construction)

        override fun through(id: SketchCurveId, point: (SketchPointId) -> SketchPointId) =
            copy(id = id, start = point(start), end = point(end))
    }
}

/** A constraint on a sketch: a geometric relation, or a size given as an expression and stored as written. */
@Serializable
sealed interface SketchConstraint {
    @Serializable
    @SerialName("coincident")
    data class Coincident(val a: SketchPointId, val b: SketchPointId) : SketchConstraint

    @Serializable
    @SerialName("horizontal")
    data class Horizontal(val line: SketchCurveId) : SketchConstraint

    @Serializable
    @SerialName("vertical")
    data class Vertical(val line: SketchCurveId) : SketchConstraint

    @Serializable
    @SerialName("parallel")
    data class Parallel(val a: SketchCurveId, val b: SketchCurveId) : SketchConstraint

    /**
     * Curve [curve] [value] from curve [from], to the side it was drawn on: a line along a line, both its ends that far
     * from it, a circle or an arc round the same centre, its radius that much more or less. Its size is shown at [shownAt].
     */
    @Serializable
    @SerialName("offset")
    data class Offset(val curve: SketchCurveId, val from: SketchCurveId, val value: String, val shownAt: ShownAt? = null) : SketchConstraint

    /** Points [a] and [b] mirror each other about [line]: as far either side of it, and level along it. */
    @Serializable
    @SerialName("symmetric")
    data class Symmetric(val a: SketchPointId, val b: SketchPointId, val line: SketchCurveId) : SketchConstraint

    /**
     * A linear pattern: [copies] of [points], each copy's points in the order of [points], the n-th copy n times [value]
     * on from them along the line [along] runs, from its start to its end, or along the sketch's X without one. A copy
     * taken out leaves its place empty. A change to what is copied, or to the spacing, moves every copy.
     */
    @Serializable
    @SerialName("linearPattern")
    data class LinearPattern(
        val points: List<SketchPointId>,
        val copies: List<List<SketchPointId>>,
        val value: String,
        val along: SketchCurveId? = null,
        val shownAt: ShownAt? = null,
    ) : SketchConstraint

    /**
     * A circular pattern: [copies] of [points], each copy's points in the order of [points], the n-th copy turned n times
     * [value] anticlockwise about [centre]; a copy taken out leaves its place empty. A change to what is copied, to the
     * centre or to the angle moves every copy.
     */
    @Serializable
    @SerialName("circularPattern")
    data class CircularPattern(
        val points: List<SketchPointId>,
        val copies: List<List<SketchPointId>>,
        val centre: SketchPointId,
        val value: String,
        val shownAt: ShownAt? = null,
    ) : SketchConstraint

    /** Lines [a] and [b] on one straight line: both ends of [b] on the line through [a]. */
    @Serializable
    @SerialName("collinear")
    data class Collinear(val a: SketchCurveId, val b: SketchCurveId) : SketchConstraint

    @Serializable
    @SerialName("perpendicular")
    data class Perpendicular(val a: SketchCurveId, val b: SketchCurveId) : SketchConstraint

    /** Two lines of one length, or two circles or arcs of one radius. */
    @Serializable
    @SerialName("equal")
    data class Equal(val a: SketchCurveId, val b: SketchCurveId) : SketchConstraint

    /** [point] on [curve]: on a line's line, or a circle's or an arc's circle. */
    @Serializable
    @SerialName("on-curve")
    data class OnCurve(val point: SketchPointId, val curve: SketchCurveId) : SketchConstraint

    /** [point] halfway along [line], between its ends. */
    @Serializable
    @SerialName("midpoint")
    data class Midpoint(val point: SketchPointId, val line: SketchCurveId) : SketchConstraint

    /**
     * [line] touching [curve], a circle or an arc, on the side of the line it is drawn on; with [at], at that end of
     * the line, which lies on the curve.
     */
    @Serializable
    @SerialName("tangent")
    data class Tangent(val line: SketchCurveId, val curve: SketchCurveId, val at: SketchPointId? = null) : SketchConstraint

    /** Circles or arcs [a] and [b] touching: outside each other, or one inside the other, as they are drawn. */
    @Serializable
    @SerialName("rounds-touching")
    data class RoundsTouching(val a: SketchCurveId, val b: SketchCurveId) : SketchConstraint

    /** Circles or arcs [a] and [b] round one centre. */
    @Serializable
    @SerialName("concentric")
    data class Concentric(val a: SketchCurveId, val b: SketchCurveId) : SketchConstraint

    /**
     * [point] [value] from [curve], on the side it is drawn on: square to a line, or from a circle's or an arc's round,
     * outside or inside it as drawn. Its size is shown at [shownAt].
     */
    @Serializable
    @SerialName("point-gap")
    data class PointGap(val point: SketchPointId, val curve: SketchCurveId, val value: String, val shownAt: ShownAt? = null) :
        SketchConstraint

    /**
     * Curves [a] and [b] [value] apart where they are nearest, as drawn: two lines held parallel that far apart, a line
     * and a circle or an arc, or two circles or arcs, outside each other or one inside the other (round one centre, the
     * gap between their radii). Its size is shown at [shownAt].
     */
    @Serializable
    @SerialName("curve-gap")
    data class CurveGap(val a: SketchCurveId, val b: SketchCurveId, val value: String, val shownAt: ShownAt? = null) : SketchConstraint

    /** [point] staying where it is. */
    @Serializable
    @SerialName("fixed")
    data class Fixed(val point: SketchPointId) : SketchConstraint

    /** [a] and [b] [value] apart; its size shown at [shownAt]. */
    @Serializable
    @SerialName("distance")
    data class Distance(val a: SketchPointId, val b: SketchPointId, val value: String, val shownAt: ShownAt? = null) : SketchConstraint

    /** [b] lies [value] to the right of [a]: a negative value is to the left. Its size is shown at [shownAt]. */
    @Serializable
    @SerialName("horizontal-distance")
    data class HorizontalDistance(val a: SketchPointId, val b: SketchPointId, val value: String, val shownAt: ShownAt? = null) :
        SketchConstraint

    /** [b] lies [value] above [a]: a negative value is below. Its size is shown at [shownAt]. */
    @Serializable
    @SerialName("vertical-distance")
    data class VerticalDistance(val a: SketchPointId, val b: SketchPointId, val value: String, val shownAt: ShownAt? = null) :
        SketchConstraint

    /** [curve], a circle or an arc, [value] in radius; its size shown at [shownAt]. */
    @Serializable
    @SerialName("radius")
    data class Radius(val curve: SketchCurveId, val value: String, val shownAt: ShownAt? = null) : SketchConstraint

    /**
     * Lines [a] and [b] at [value] to each other: the angle between their arms, each from where their lines meet
     * towards the line's far end, as [dittocad.model.evaluation.angleArms] finds them; its size shown at [shownAt].
     */
    @Serializable
    @SerialName("angle")
    data class Angle(val a: SketchCurveId, val b: SketchCurveId, val value: String, val shownAt: ShownAt? = null) : SketchConstraint

    /**
     * [curve] held where [edge] of the model lies, seen square to the sketch: a line's ends at the edge's, a circle's or
     * an arc's centre, radius and ends at its, a spline on it whole. A spline on an edge that closes on itself lies on
     * one [half] of it, the first from where the edge starts or the second. It follows the edge as the model changes;
     * taken away, the curve stays where it was, a curve like any other (report 352).
     */
    @Serializable
    @SerialName("uses-edge")
    data class UsesEdge(val curve: SketchCurveId, val edge: UsedEdge, val half: Int? = null) : SketchConstraint
}

/**
 * An edge of volume [body] by the two faces it lies between, each by the name its feature gave it; where those faces
 * share several edges, the [piece]th of them, in the order of their middles along x, then y, then z.
 */
@Serializable
data class UsedEdge(val body: BodyId, val edge: EdgeReference, val piece: Int = 0)

/**
 * Where a sketch's size is shown, where it was dragged to: in the sketch's plane, [x] across and [y] up from the middle
 * of what it measures, a radius's from its centre. None, it is shown where it reads best of itself.
 */
@Serializable
data class ShownAt(val x: Double, val y: Double)

/** Where the size a sketch measures of [curve], its length or its radius where no dimension holds it, was dragged [to]. */
@Serializable
data class MeasuredAt(val curve: SketchCurveId, val to: ShownAt)

/**
 * A sketch: points and curves held in shape by its constraints, whose closed loops bound the regions a feature sweeps.
 * It lies on the principal [plane] through [origin]; or, with [origin] read in that frame's axes as where it is moved
 * to, in its [parent] sketch's frame, on the frozen plane [fixed], on the flat face [faceLink] finds (or, as older files
 * name it, [face]), or on the construction plane [on]. On a face, the sketch's axes are the face's and its normal points
 * out of the body. It follows what it lies on as the part changes: a child sketch moves with its parent, which never
 * reads its children nor they each other. A size it measures, where no dimension holds it, is shown where [measuredAt]
 * says it was dragged to.
 */
@Serializable
data class SketchDefinition(
    val plane: SketchPlane = SketchPlane.XY,
    val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
    val face: FaceReference? = null,
    val points: List<SketchPoint> = emptyList(),
    val curves: List<SketchCurve> = emptyList(),
    val constraints: List<SketchConstraint> = emptyList(),
    val nextId: Int = 1,
    val on: FeatureId? = null,
    val parent: FeatureId? = null,
    val faceLink: FaceLink? = null,
    val fixed: FixedPlane? = null,
    val measuredAt: List<MeasuredAt> = emptyList(),
    val texts: List<SketchText> = emptyList(),
) {
    /** The points by id, found once a sketch; the first of an id. */
    val pointsById: Map<SketchPointId, SketchPoint> by lazy { points.asReversed().associateBy { it.id } }

    /** The curves by id, found once a sketch; the first of an id. */
    val curvesById: Map<SketchCurveId, SketchCurve> by lazy { curves.asReversed().associateBy { it.id } }

    val linesAt: Map<SketchPointId, List<SketchCurve.Line>> by lazy {
        curves.filterIsInstance<SketchCurve.Line>().flatMap { line -> line.points.map { it to line } }
            .groupBy({ it.first }, { it.second })
    }

    /** The texts by id, found once a sketch; the first of an id. */
    val textsById: Map<String, SketchText> by lazy { texts.asReversed().associateBy { it.id } }

    val axisHolds: Map<SketchCurveId, Int> by lazy {
        constraints.mapIndexedNotNull { index, hold ->
            when (hold) {
                is SketchConstraint.Horizontal -> hold.line to index
                is SketchConstraint.Vertical -> hold.line to index
                else -> null
            }
        }.toMap()
    }

    val linesBetween: Map<Set<SketchPointId>, SketchCurveId> by lazy {
        curves.filterIsInstance<SketchCurve.Line>().associate { setOf(it.start, it.end) to it.id }
    }

    val rightAngles: Map<SketchCurveId, Set<SketchCurveId>> by lazy {
        constraints.filterIsInstance<SketchConstraint.Perpendicular>()
            .flatMap { listOf(it.a to it.b, it.b to it.a) }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }

    /** Text [text] written from point [anchor], made with a new id; returns the sketch and the id. */
    fun addingText(anchor: SketchPointId, text: String, height: String): Pair<SketchDefinition, String> {
        val id = "T$nextId"
        return copy(texts = texts + SketchText(id, anchor, text, height), nextId = nextId + 1) to id
    }

    /** A new point at ([x], [y]), or, given a height [z], a free point that far off the plane; returns the sketch and the point's id. */
    fun addingPoint(x: Double, y: Double, z: Double? = null): Pair<SketchDefinition, SketchPointId> {
        val id = SketchPointId("P$nextId")
        return copy(points = points + SketchPoint(id, x, y, z), nextId = nextId + 1) to id
    }

    /** Whether any point is free, off the plane: a 3D sketch rather than a 2D one, by what it holds, never by a switch. */
    val hasFreePoints: Boolean get() = points.any { it.free }

    /** [curve], made with a new id; returns the sketch and the id. */
    fun addingCurve(curve: (SketchCurveId) -> SketchCurve): Pair<SketchDefinition, SketchCurveId> {
        val id = SketchCurveId("C$nextId")
        return copy(curves = curves + curve(id), nextId = nextId + 1) to id
    }

    fun constrained(constraint: SketchConstraint): SketchDefinition = copy(constraints = constraints + constraint)
}
