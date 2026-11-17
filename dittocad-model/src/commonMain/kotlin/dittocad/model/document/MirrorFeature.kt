package dittocad.model.document

import dittocad.code.Frontend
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
) : FeatureDefinition {

    override fun withOperation(operation: Operation): MirrorFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> =
        (plane as? PlaneReference.Principal)?.origin?.flatMap(::namesIn).orEmpty().toSet()

    override val repeatedBody: BodyId? get() = body

    override val repeated: FeatureId get() = source

    override fun relinking(from: FaceLink, to: FaceLink): MirrorFeature = copy(plane = plane.relinked(from, to))
}
