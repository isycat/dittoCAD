package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The bodies the faces [open] lie on, and the [bodies] named, hollowed to walls [thickness] thick: what lies within
 * that of their outside kept, the rest cut away, and the faces [open] taken off so the hollow opens through them.
 * The walls go [inward] from the body's faces, [outward] from them with the body as their hollow, or both; a shell
 * says which of the two it takes, either or both.
 */
@Serializable
@SerialName("shell")
data class ShellFeature(
    val thickness: String,
    val open: List<FaceReference> = emptyList(),
    val bodies: List<BodyId> = emptyList(),
    val inward: Boolean = true,
    val outward: Boolean = false,
) : FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(thickness)

    override fun without(reference: FeatureReference): ShellFeature? = when (reference) {
        is FeatureReference.Face -> copy(open = open - reference.face)
        is FeatureReference.Body -> copy(bodies = bodies - reference.body)
        is FeatureReference.Edge -> this
    }.takeIf { it.open.isNotEmpty() || it.bodies.isNotEmpty() }

    override val facesRead: List<FaceReference> get() = open

    override fun repointing(from: FaceReference, to: FaceReference) = copy(open = open.map { it.repointed(from, to) })

    override val bodiesRead: List<BodyId> get() = bodies

    override val references: List<FeatureReference> get() = open.map(FeatureReference::Face) + bodies.map(FeatureReference::Body)
}
