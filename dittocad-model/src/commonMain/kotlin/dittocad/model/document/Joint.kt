package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Two parts held to each other: face [a] of one and face [b] of another, as [holds] says, at [value] where it holds to a
 * distance or an angle; or, where it is one of [JointKind.stops], kept from [value] to [upTo] apart as the parts are
 * dragged, or held [at] a size between them, where it is given: a hinge set to an angle, a slider to a travel. The document places its parts so every joint holds, the first part staying where it is; each time a part
 * changes, its faces are measured anew and the parts placed again, so a joint holds through any edit.
 */
@Serializable
data class Joint(
    val name: String,
    val a: PartFace,
    val b: PartFace,
    val holds: JointKind,
    val value: String = "0 mm",
    val upTo: String = "0 mm",
    val at: String? = null,
)

/**
 * An end of a joint: a face of [part], by the face's name in it; or, written `origin` or `origin:E3`, the origin of the
 * part or of one of its elements, a point with the part's own axes.
 */
@Serializable
data class PartFace(val part: PartId, val face: FaceReference) {
    /** Whether this end is an origin, the part's or an element's, not a face. */
    val isOrigin: Boolean get() = face.value == ORIGIN || face.value.startsWith("$ORIGIN:")

    /** The element whose origin this end is; null for the part's own, or a face. */
    val originOf: ElementId? get() = face.value.substringAfter("$ORIGIN:", "").ifEmpty { null }?.let(::ElementId)

    companion object {
        /** The origin of [element] of [part], or of the part itself with none. */
        fun origin(part: PartId, element: ElementId? = null) =
            PartFace(part, FaceReference(element?.let { "$ORIGIN:${it.value}" } ?: ORIGIN))

        private const val ORIGIN = "origin"
    }
}

/**
 * How a joint holds two parts: by the word it is called, and whether it holds to a [length] or an angle it is given; or,
 * where it [limits], the one way it leaves the parts free to move kept between a [length] or angle and another.
 */
@Serializable
enum class JointKind(
    val word: String,
    val sized: Boolean = false,
    val length: Boolean = false,
    val stops: Boolean = false,
    val limits: Boolean = false,
) {
    /** Two flat faces against each other, facing. */
    @SerialName("mate")
    MATE("mate"),

    /** Two flat faces facing each other a distance apart. */
    @SerialName("distance")
    DISTANCE("distance", sized = true, length = true),

    /** Two round faces on one axis. */
    @SerialName("concentric")
    CONCENTRIC("concentric"),

    /** Two round balls' centres, or origins, at one place, free to turn every way about it: a ball joint. */
    @SerialName("ball")
    BALL("ball"),

    /** Two faces' planes or axes running the same way. */
    @SerialName("parallel")
    PARALLEL("parallel"),

    /** Two faces' planes or axes at an angle. */
    @SerialName("angle")
    ANGLE("angle", sized = true),

    /** Two faces' planes or axes square to each other. */
    @SerialName("perpendicular")
    PERPENDICULAR("perpendicular"),

    /** A round face resting on a flat face, touching it along a line. */
    @SerialName("tangent")
    TANGENT("tangent"),

    /**
     * Two round faces, or origins' Z axes, on one axis, the parts free only to turn about it, not to slide along it: a
     * hinge, turned from where it was made no less than its value and no more than its upTo, where the two differ.
     */
    @SerialName("hinge")
    HINGE("hinge", limits = true),

    /**
     * Two round faces, or origins' Z axes, on one axis, the parts free only to slide along it, not to turn about it: a
     * slider, slid from where it was made no less than its value and no further than its upTo, where the two differ.
     */
    @SerialName("slider")
    SLIDER("slider", length = true, limits = true),

    /** Two parts held as one, as they stand. */
    @SerialName("fixed")
    FIXED("fixed"),

    /** How far a face of one part may lie from a flat face of the other, along its normal, as a slider's stops. */
    @SerialName("slide-stops")
    SLIDE_STOPS("slide stops", sized = true, length = true, stops = true),

    /** How far apart the planes or axes of two faces may turn, as a hinge's stops. */
    @SerialName("turn-stops")
    TURN_STOPS("turn stops", sized = true, stops = true),
}

/**
 * Where [part] is placed in the document: its own origin at [origin], its own X and Y along [x] and [y]. A part without
 * one stands where its own features put it.
 */
@Serializable
data class PartPlace(
    val part: PartId,
    val origin: List<Double> = listOf(0.0, 0.0, 0.0),
    val x: List<Double> = listOf(1.0, 0.0, 0.0),
    val y: List<Double> = listOf(0.0, 1.0, 0.0),
)
