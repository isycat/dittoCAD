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
 * A point of a sketch where it was last placed or solved, in millimetres in the sketch's plane: where solving starts,
 * so a sketch solves to the shape nearest what was drawn. Its place is the solver's to change, not a size the user set.
 */
@Serializable
data class SketchPoint(val id: SketchPointId, val x: Double, val y: Double)

/**
 * A curve of a sketch, by the points it is drawn through. A [construction] curve guides the drawing, constrained and
 * constraining as any other, but bounds no region and is drawn dashed.
 */
@Serializable
sealed interface SketchCurve {
    val id: SketchCurveId
    val construction: Boolean

    /** [this] curve made a construction curve, or a curve that bounds regions again. */
    fun asConstruction(construction: Boolean): SketchCurve = when (this) {
        is Line -> copy(construction = construction)
        is Circle -> copy(construction = construction)
        is Arc -> copy(construction = construction)
    }

    @Serializable
    @SerialName("line")
    data class Line(
        override val id: SketchCurveId,
        val start: SketchPointId,
        val end: SketchPointId,
        override val construction: Boolean = false,
    ) : SketchCurve

    /** A circle around [centre]; [radius] is where it was last placed or solved, as a point's place is. */
    @Serializable
    @SerialName("circle")
    data class Circle(
        override val id: SketchCurveId,
        val centre: SketchPointId,
        val radius: Double,
        override val construction: Boolean = false,
    ) : SketchCurve

    /** An arc around [centre], counterclockwise from [start] to [end], both on the circle of [radius]. */
    @Serializable
    @SerialName("arc")
    data class Arc(
        override val id: SketchCurveId,
        val centre: SketchPointId,
        val start: SketchPointId,
        val end: SketchPointId,
        val radius: Double,
        override val construction: Boolean = false,
    ) : SketchCurve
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

    /** [line] touching [curve], a circle or an arc, on the side of the line it is drawn on. */
    @Serializable
    @SerialName("tangent")
    data class Tangent(val line: SketchCurveId, val curve: SketchCurveId) : SketchConstraint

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
     * an arc's centre, radius and ends at its. It follows the edge as the model changes; taken away, the curve stays
     * where it was, a curve like any other (report 352).
     */
    @Serializable
    @SerialName("uses-edge")
    data class UsesEdge(val curve: SketchCurveId, val edge: UsedEdge) : SketchConstraint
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
) {
    /** A new point at ([x], [y]); returns the sketch and the point's id. */
    fun addingPoint(x: Double, y: Double): Pair<SketchDefinition, SketchPointId> {
        val id = SketchPointId("P$nextId")
        return copy(points = points + SketchPoint(id, x, y), nextId = nextId + 1) to id
    }

    /** [curve], made with a new id; returns the sketch and the id. */
    fun addingCurve(curve: (SketchCurveId) -> SketchCurve): Pair<SketchDefinition, SketchCurveId> {
        val id = SketchCurveId("C$nextId")
        return copy(curves = curves + curve(id), nextId = nextId + 1) to id
    }

    fun constrained(constraint: SketchConstraint): SketchDefinition = copy(constraints = constraints + constraint)
}
