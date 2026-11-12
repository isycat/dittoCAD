package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The volume feature [source] made or acted with, or [body] as every other feature leaves it where one is named
 * ([source] made it), reflected in [plane], acting as [operation] says: a new body, or added to, cut from or
 * intersected with the bodies it meets.
 */
@Serializable
@SerialName("mirror")
data class MirrorFeature(
    val source: FeatureId,
    val plane: PlaneReference = PlaneReference.Principal(),
    override val operation: Operation = Operation.NewBody,
    val body: BodyId? = null,
) : FeatureDefinition
