package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A ball of [radius] about [origin], made, cut, added or intersected as [operation] says. */
@Serializable
@SerialName("sphere")
data class SphereFeature(
    val radius: String,
    val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
    override val operation: Operation = Operation.NewBody,
) : FeatureDefinition {

    override fun withOperation(operation: Operation): SphereFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> = (namesIn(radius) + origin.flatMap(::namesIn)).toSet()
}
