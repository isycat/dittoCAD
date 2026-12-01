package dittocad.model.document

import dittocad.code.Frontend
import dittocad.exchange.archive.PackedText
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * A solid given as it is (docs/terminology.md: solid): read from a STEP file, or made as a [shape] such as a sphere.
 *
 * Read from a file: the solids of a STEP file, [step] its text as it was read, each a new volume named as the file
 * names it, its faces keeping the file's names under the feature's own. [file] is the name it was read from. A file
 * opened since version 44 is one solid to a feature: [step] that solid alone, as
 * [StepSplit][dittocad.exchange.step.StepSplit] keeps it, [placing] the motion the file's assemblies put it in place by
 * (the rows of its matrix, each with its move), and [origin] where it is moved to from there, three lengths, as a
 * script's volumes are. Such a solid is the feature's own volume, named as the feature is; a feature without [placing]
 * holds a whole file, each solid named as it names it.
 *
 * Made as a [shape]: no file, its sizes the shape's own, about [origin], made, cut, added or intersected as [operation]
 * says. A shape is a way of making a solid, never a kind of element (owner, 2026-11-16); the interface still names it
 * by its shape. [step] is held packed in memory ([PackedText]) and written as its text.
 */
@Serializable
@SerialName("imported")
data class ImportedFeature(
    val file: String = "",
    @Serializable(with = TextAsWritten::class)
    val step: PackedText = PackedText.EMPTY,
    val placing: List<Double>? = null,
    val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
    val shape: SolidShape? = null,
    override val operation: Operation? = null,
) : FeatureDefinition {
    /** Whether it is read from a file, rather than made as a shape. */
    val fromFile: Boolean get() = shape == null

    override fun withOperation(operation: Operation): ImportedFeature = if (shape != null) copy(operation = operation) else this

    override fun toString(): String = if (shape != null) {
        "Solid(shape=$shape, origin=$origin, operation=$operation)"
    } else {
        "Imported(file=$file, step=${step.characters} characters #${step.hashCode()}, placing=$placing, origin=$origin)"
    }

    override fun namesRead(scripts: Frontend?): Set<String> = (origin.flatMap(::namesIn) + shape?.namesRead().orEmpty()).toSet()
}

/** A text held packed in memory, written and read as the text itself: the stored form is the text. */
internal object TextAsWritten : KSerializer<PackedText> {
    override val descriptor = PrimitiveSerialDescriptor("dittocad.PackedText", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: PackedText) = encoder.encodeString(value.text())

    override fun deserialize(decoder: Decoder): PackedText = PackedText.of(decoder.decodeString())
}

/** The shape a solid is made as, its sizes maths texts. */
@Serializable
sealed interface SolidShape {
    fun namesRead(): List<String>

    /** A ball of [radius]. */
    @Serializable
    @SerialName("sphere")
    data class Sphere(val radius: String) : SolidShape {
        override fun namesRead(): List<String> = namesIn(radius).toList()
    }
}

/** A solid made as a sphere, with its operation: a new volume where none was said. */
fun sphere(radius: String, origin: List<String> = listOf("0 mm", "0 mm", "0 mm"), operation: Operation = Operation.NewBody) =
    ImportedFeature(origin = origin, shape = SolidShape.Sphere(radius), operation = operation)

/** The sphere this solid is made as, where it is one. */
val FeatureDefinition.sphere: SolidShape.Sphere? get() = (this as? ImportedFeature)?.shape as? SolidShape.Sphere
