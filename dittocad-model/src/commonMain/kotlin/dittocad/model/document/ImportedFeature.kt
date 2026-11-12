package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The solids of a STEP file, [step] its text as it was read, each a new volume named as the file names it, its faces
 * keeping the file's names under the feature's own. [file] is the name it was read from. A file opened since version
 * 44 is one solid to a feature: [step] that solid alone, as [StepSplit][dittocad.exchange.step.StepSplit] keeps it,
 * [placing] the motion the file's assemblies put it in place by (the rows of its matrix, each with its move), and
 * [origin] where it is moved to from there, three lengths, as a script's volumes are. Such a solid is the feature's
 * own volume, named as the feature is; a feature without [placing] holds a whole file, each solid named as it names it.
 */
@Serializable
@SerialName("imported")
data class ImportedFeature(
    val file: String,
    val step: String,
    val placing: List<Double>? = null,
    val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
) : FeatureDefinition {
    override fun toString(): String =
        "Imported(file=$file, step=${step.length} characters #${step.hashCode()}, placing=$placing, origin=$origin)"

    override fun namesRead(scripts: Frontend?): Set<String> = origin.flatMap(::namesIn).toSet()
}
