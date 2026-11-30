package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A sketch drawn in space, not on a plane: points anywhere, lines between them, and constraints among them and against
 * the model's faces, edges and axes (owner's brief).
 * It is a sketch, of the sketch kind: one whose [SketchDefinition.space] is set, its plane unused.
 */
@Serializable
data class SpaceSketch(
    val points: List<SpacePoint> = emptyList(),
    val lines: List<SpaceLine> = emptyList(),
    val constraints: List<SpaceConstraint> = emptyList(),
) {
    /** The lines by id, found once a sketch; the first of an id. */
    val linesById: Map<SketchCurveId, SpaceLine> by lazy { lines.asReversed().associateBy { it.id } }

    /** The points' ids, found once a sketch. */
    val pointIds: Set<SketchPointId> by lazy { points.mapTo(HashSet()) { it.id } }
}

/** A point of a sketch in space, where it was last drawn or solved, in millimetres. */
@Serializable
data class SpacePoint(val id: SketchPointId, val x: Double, val y: Double, val z: Double)

/** A straight line of a sketch in space from [start] to [end]; a [construction] line guides and sweeps nothing. */
@Serializable
data class SpaceLine(val id: SketchCurveId, val start: SketchPointId, val end: SketchPointId, val construction: Boolean = false)

/** What of the model a constraint of a sketch in space holds to: a face, an edge, or one of the model's axes. */
@Serializable
sealed interface ModelPlace {
    /** The face [link] finds: flat, a cylinder's or a sphere's. */
    @Serializable
    @SerialName("face")
    data class Face(val link: FaceLink) : ModelPlace

    /** A straight edge of the model. */
    @Serializable
    @SerialName("edge")
    data class Edge(val edge: UsedEdge) : ModelPlace

    /** The model's X, Y or Z axis, through the origin. */
    @Serializable
    @SerialName("axis")
    data class OfAxis(val axis: Axis) : ModelPlace
}

/** A constraint of a sketch in space, among its points and lines, or holding them to the model. */
@Serializable
sealed interface SpaceConstraint {
    /** Points [a] and [b] at one place. */
    @Serializable
    @SerialName("coincident")
    data class Coincident(val a: SketchPointId, val b: SketchPointId) : SpaceConstraint

    /** Points [a] and [b] the length [value] apart. */
    @Serializable
    @SerialName("distance")
    data class Distance(val a: SketchPointId, val b: SketchPointId, val value: String) : SpaceConstraint

    /** [line] the length [value]. */
    @Serializable
    @SerialName("length")
    data class Length(val line: SketchCurveId, val value: String) : SpaceConstraint

    /** [line] along [place]: an axis, a straight edge, or a flat face's normal, square to it. */
    @Serializable
    @SerialName("along")
    data class Along(val line: SketchCurveId, val place: ModelPlace) : SpaceConstraint

    /** Lines [a] and [b] parallel. */
    @Serializable
    @SerialName("parallel")
    data class Parallel(val a: SketchCurveId, val b: SketchCurveId) : SpaceConstraint

    /** Lines [a] and [b] square to each other. */
    @Serializable
    @SerialName("perpendicular")
    data class Perpendicular(val a: SketchCurveId, val b: SketchCurveId) : SpaceConstraint

    /** Lines [a] and [b] at the angle [value] between their directions. */
    @Serializable
    @SerialName("angle")
    data class Angle(val a: SketchCurveId, val b: SketchCurveId, val value: String) : SpaceConstraint

    /**
     * [point] on [place]: a face, flat or round, an edge's line or an axis; where [value] is given, that far off a flat
     * face, out along its normal.
     */
    @Serializable
    @SerialName("on")
    data class On(val point: SketchPointId, val place: ModelPlace, val value: String? = null) : SpaceConstraint

    /** [line] parallel to the flat face [place], running along it. */
    @Serializable
    @SerialName("along-face")
    data class AlongFace(val line: SketchCurveId, val place: ModelPlace) : SpaceConstraint

    /** [point] held where it is. */
    @Serializable
    @SerialName("fixed")
    data class Fixed(val point: SketchPointId) : SpaceConstraint
}

/** The expression [constraint] holds a size by, or null where it holds none. */
fun spaceValueOf(constraint: SpaceConstraint): String? = when (constraint) {
    is SpaceConstraint.Distance -> constraint.value
    is SpaceConstraint.Length -> constraint.value
    is SpaceConstraint.Angle -> constraint.value
    is SpaceConstraint.On -> constraint.value
    is SpaceConstraint.Coincident, is SpaceConstraint.Along, is SpaceConstraint.Parallel, is SpaceConstraint.Perpendicular,
    is SpaceConstraint.AlongFace, is SpaceConstraint.Fixed,
    -> null
}

/** [this] sketch in space with a new point at ([x], [y], [z]) in [sketch]'s ids; returns both and the point's id. */
fun SketchDefinition.addingSpacePoint(x: Double, y: Double, z: Double): Pair<SketchDefinition, SketchPointId> {
    val id = SketchPointId("P$nextId")
    val space = space ?: SpaceSketch()
    return copy(space = space.copy(points = space.points + SpacePoint(id, x, y, z)), nextId = nextId + 1) to id
}

/** [this] sketch in space with a new line from [start] to [end]; returns it and the line's id. */
fun SketchDefinition.addingSpaceLine(start: SketchPointId, end: SketchPointId): Pair<SketchDefinition, SketchCurveId> {
    val id = SketchCurveId("C$nextId")
    val space = space ?: SpaceSketch()
    return copy(space = space.copy(lines = space.lines + SpaceLine(id, start, end)), nextId = nextId + 1) to id
}

/** [this] sketch in space with [constraint] added. */
fun SketchDefinition.spaceConstrained(constraint: SpaceConstraint): SketchDefinition {
    val space = space ?: SpaceSketch()
    return copy(space = space.copy(constraints = space.constraints + constraint))
}
