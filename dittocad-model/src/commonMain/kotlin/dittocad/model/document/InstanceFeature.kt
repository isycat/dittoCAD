package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A linked instance of element [element]: the volumes it makes, as its own features make them, placed again, turned
 * [angles] about X, then Y, then Z through the element's origin, then moved [origin] from there, acting as [operation]
 * says. It follows every edit of the element, and an edit made on it is made on the element. Unlinked, it becomes a copy of the element's
 * features of its own.
 */
@Serializable
@SerialName("instance")
data class InstanceFeature(
    val element: ElementId,
    val origin: List<String> = AT_ORIGIN,
    val angles: List<String> = UNTURNED,
    override val operation: Operation = Operation.NewBody,
) : FeatureDefinition {
    override fun withOperation(operation: Operation): InstanceFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> = (origin + angles).flatMap(::namesIn).toSet()
}

/** Three angles of nothing: an instance turned no way. */
val UNTURNED = listOf("0 deg", "0 deg", "0 deg")
