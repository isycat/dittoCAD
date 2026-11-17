package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The faces [faces] tilted by [angle] for pulling from a mould: each turned about where it crosses the neutral plane,
 * the principal [plane] through [origin], so its body narrows along the plane's normal, or against it where
 * [flipped]. Flat faces and round ones about the pull draft; a hole widens.
 */
@Serializable
@SerialName("draft")
data class DraftFeature(
    val faces: List<FaceReference>,
    val angle: String = "3 deg",
    val plane: SketchPlane = SketchPlane.XY,
    val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
    val flipped: Boolean = false,
) : FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(angle) + origin.flatMap(::namesIn)

    override val facesMoved: List<FaceReference> get() = faces

    override val facesRead: List<FaceReference> get() = faces

    override fun repointing(from: FaceReference, to: FaceReference) = copy(faces = faces.map { it.repointed(from, to) })

    override fun without(reference: FeatureReference): DraftFeature? = when (reference) {
        is FeatureReference.Face -> copy(faces = faces - reference.face).takeIf { it.faces.isNotEmpty() }
        else -> this
    }

    override val references: List<FeatureReference> get() = faces.map(FeatureReference::Face)
}
