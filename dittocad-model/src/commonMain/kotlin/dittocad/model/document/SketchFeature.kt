package dittocad.model.document

import dittocad.code.Frontend
import dittocad.model.evaluation.namesIn
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A sketch: it makes no body itself, and the features that sweep its regions do. */
@Serializable
@SerialName("sketch")
data class SketchFeature(val sketch: SketchDefinition) : FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(sketch)
}
