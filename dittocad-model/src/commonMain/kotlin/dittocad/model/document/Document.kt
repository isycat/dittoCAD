package dittocad.model.document

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/** A feature's identity: assigned once, never reused, kept through every edit and every save. */
@Serializable
@JvmInline
value class FeatureId(val value: String) : Comparable<FeatureId> {
    /** The number in the id, so F10 sorts after F9. */
    private val ordinal: Int get() = value.drop(1).toIntOrNull() ?: Int.MAX_VALUE

    override fun compareTo(other: FeatureId): Int = compareValuesBy(this, other, { it.ordinal }, { it.value })

    override fun toString(): String = value
}

/** An element's identity: assigned once, never reused, kept through every edit and every save. */
@Serializable
@JvmInline
value class ElementId(val value: String) : Comparable<ElementId> {
    /** The number in the id, so E10 sorts after E9. */
    private val ordinal: Int get() = value.drop(1).toIntOrNull() ?: Int.MAX_VALUE

    override fun compareTo(other: ElementId): Int = compareValuesBy(this, other, { it.ordinal }, { it.value })

    override fun toString(): String = value
}

/**
 * A part of the part: the features and elements whose element or [parent] it is. Its features act on its own bodies
 * only, those it and its elements make; the features around it act on those bodies as on any other. The part itself
 * is the element with no id, so [parent] null means the part.
 */
@Serializable
data class Element(val id: ElementId, val name: String, val parent: ElementId? = null)

/** A body's identity: the feature that made it, and for a program, the name it declared the body under. */
@Serializable
@JvmInline
value class BodyId(val value: String) : Comparable<BodyId> {
    val creator: FeatureId get() = FeatureId(value.substringBefore('/'))

    override fun compareTo(other: BodyId): Int = compareValuesBy(this, other, { it.creator }, { it.value })

    override fun toString(): String = value

    companion object {
        fun of(feature: FeatureId, declared: String? = null): BodyId = BodyId(declared?.let { "${feature.value}/$it" } ?: feature.value)
    }
}

/** A parameter the document owns, written as an expression of units and other parameters: `40 mm`, `width / 2`. */
@Serializable
data class Parameter(val name: String, val expression: String)

/** The named construction planes an extrusion can be drawn on. */
@Serializable
enum class SketchPlane { XY, XZ, YZ }

/** A closed profile with dimensions as expressions. */
@Serializable
sealed interface ProfileDefinition {
    /** A rectangle with one corner at the sketch origin. */
    @Serializable
    @SerialName("rectangle")
    data class Rectangle(val width: String, val height: String) : ProfileDefinition

    /** A circle centred on the sketch origin. */
    @Serializable
    @SerialName("circle")
    data class Circle(val radius: String) : ProfileDefinition

    /** The regions a sketch feature's closed loops bound, on the sketch's own plane: the extrusion's plane and origin do not apply. */
    @Serializable
    @SerialName("sketched")
    data class Sketched(val sketch: FeatureId) : ProfileDefinition
}

/** Whether target bodies are found from the geometry or only those listed are used. */
@Serializable
enum class TargetMode { INFERRED, LISTED }

/**
 * Which bodies an operation acts on. Inferred: every body its volume overlaps when it applies, plus [include], minus
 * [exclude]. Listed: exactly [include]. Overrides are kept with the feature, so they survive every recomputation.
 */
@Serializable
data class TargetScope(
    val mode: TargetMode = TargetMode.INFERRED,
    val include: List<BodyId> = emptyList(),
    val exclude: List<BodyId> = emptyList(),
)

/** What an extrusion does with the volume it sweeps. */
@Serializable
sealed interface ExtrudeOperation {
    @Serializable
    @SerialName("new-body")
    data object NewBody : ExtrudeOperation

    /** Removes the swept volume from its targets; the volume itself stays part of the feature. */
    @Serializable
    @SerialName("cut")
    data class Cut(val targets: TargetScope = TargetScope()) : ExtrudeOperation

    /** Adds the swept volume to its targets, merging them into the first. */
    @Serializable
    @SerialName("join")
    data class Join(val targets: TargetScope = TargetScope()) : ExtrudeOperation

    /**
     * Keeps of each target only the volume it shares with the swept volume: a target sharing none is used up. The volume
     * itself stays part of the feature.
     */
    @Serializable
    @SerialName("intersect")
    data class Intersect(val targets: TargetScope = TargetScope()) : ExtrudeOperation
}

/** How a feature is defined. Visual and code-defined features share identities, parameters and evaluation. */
@Serializable
sealed interface FeatureDefinition {
    /** A profile on a plane, offset to [origin], swept [distance] along the plane's normal. */
    @Serializable
    @SerialName("extrude")
    data class Extrude(
        val profile: ProfileDefinition,
        val distance: String,
        val plane: SketchPlane = SketchPlane.XY,
        val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
        val operation: ExtrudeOperation = ExtrudeOperation.NewBody,
    ) : FeatureDefinition

    /** A Kotlin script whose `body` declarations become bodies and whose `param` declarations become parameters. */
    @Serializable
    @SerialName("code")
    data class Code(val source: String) : FeatureDefinition

    /** A sketch: it makes no body itself, and the features that sweep its regions do. */
    @Serializable
    @SerialName("sketch")
    data class Sketch(val sketch: SketchDefinition) : FeatureDefinition
}

/**
 * A feature, in [element], or the part itself when that is null. [priority] orders it after features of lower priority
 * wherever order matters and dependencies leave a choice; the default 0 suits almost every feature.
 */
@Serializable
data class Feature(
    val id: FeatureId,
    val name: String,
    val definition: FeatureDefinition,
    val priority: Int = 0,
    val suppressed: Boolean = false,
    val element: ElementId? = null,
)

/**
 * A model: its parameters, its features and the elements they are composed into. The order features evaluate in is
 * derived, never stored.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Document(
    // Written into every file, so a later build knows which version wrote it.
    @EncodeDefault val format: String = FORMAT,
    @EncodeDefault val version: Int = VERSION,
    val parameters: List<Parameter> = emptyList(),
    val features: List<Feature> = emptyList(),
    val nextFeature: Int = 1,
    val elements: List<Element> = emptyList(),
    val nextElement: Int = 1,
) {
    fun feature(id: FeatureId): Feature = features.first { it.id == id }

    fun element(id: ElementId): Element = elements.first { it.id == id }

    /** Adds a feature with a new id to [element], or to the part when that is null; returns the document and the id. */
    fun adding(name: String, definition: FeatureDefinition, priority: Int = 0, element: ElementId? = null): Pair<Document, FeatureId> {
        val id = FeatureId("F$nextFeature")
        return copy(features = features + Feature(id, name, definition, priority, element = element), nextFeature = nextFeature + 1) to id
    }

    /** Adds an empty element with a new id to [parent], or to the part when that is null; returns the document and the id. */
    fun addingElement(name: String, parent: ElementId? = null): Pair<Document, ElementId> {
        val id = ElementId("E$nextElement")
        return copy(elements = elements + Element(id, name, parent), nextElement = nextElement + 1) to id
    }

    /** [element] and every element inside it, however deep. */
    fun within(element: ElementId): Set<ElementId> = elements.filter { it.parent == element }.flatMap { within(it.id) }.toSet() + element

    /** The elements [element] is inside, the nearest first; empty for an element of the part itself. */
    fun ancestors(element: ElementId): List<ElementId> = generateSequence(element(element).parent) { element(it).parent }.toList()

    /** The document without [element], what it is composed of included. */
    fun removingElement(element: ElementId): Document {
        val gone = within(element)
        return copy(elements = elements.filterNot { it.id in gone }, features = features.filterNot { it.element in gone })
    }

    fun updating(id: FeatureId, change: (Feature) -> Feature): Document =
        copy(features = features.map { if (it.id == id) change(it) else it })

    fun withParameter(name: String, expression: String): Document {
        val replaced = parameters.map { if (it.name == name) Parameter(name, expression) else it }
        return copy(
            parameters = if (parameters.any { it.name == name }) {
                replaced
            } else {
                parameters +
                    Parameter(name, expression)
            },
        )
    }

    companion object {
        const val FORMAT = "dittocad"

        // Version 2 adds elements, a version 1 part being all the part's own features; version 3 adds sketches, version 4
        // sketches on faces; version 5 makes code features Kotlin scripts, and every file names its version; version 6
        // adds intersections.
        const val VERSION = 6
    }
}
