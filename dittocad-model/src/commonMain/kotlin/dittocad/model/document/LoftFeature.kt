package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A volume through two or more [profiles], in the order it runs through them: each one region of a sketch, a flat face,
 * or an outline frozen from either, matched to the next round its outline. What runs through them is the feature's
 * volume, made, cut, added or intersected as [operation] says.
 */
@Serializable
@SerialName("loft")
data class LoftFeature(val profiles: List<ProfileDefinition>, override val operation: Operation = Operation.NewBody) : FeatureDefinition {

    override fun withOperation(operation: Operation): LoftFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> = emptySet()

    override val sketchesRead: List<FeatureId>
        get() = profiles.mapNotNull { (it as? ProfileDefinition.Sketched)?.sketch }.distinct()

    override val faceLinksRead: List<FaceLink>
        get() = profiles.mapNotNull { (it as? ProfileDefinition.Face)?.link }

    override fun relinking(from: FaceLink, to: FaceLink): LoftFeature =
        copy(profiles = profiles.map { if (it is ProfileDefinition.Face) ProfileDefinition.Face(it.link.relinked(from, to)) else it })

    companion object {
        /** Whether a loft runs through so many [profiles]: from one to another, so more than the one it starts at. */
        fun runsThrough(profiles: Int): Boolean = profiles > 1
    }
}
