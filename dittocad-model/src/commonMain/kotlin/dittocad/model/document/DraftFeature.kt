package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The faces [faces] set at [angle] to the pull for pulling from a mould: each turned about where it crosses the neutral
 * plane, so its body narrows along that plane's normal, or against it where [flipped]. The neutral plane is the plane
 * of the flat face [neutral], pulled along that face's outward normal and following the face wherever it goes; where
 * none is named, the principal [plane] through [origin]. A hole widens.
 */
@Serializable
@SerialName("draft")
data class DraftFeature(
    val faces: List<FaceReference>,
    val angle: String = "3 deg",
    val plane: SketchPlane = SketchPlane.XY,
    val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
    val flipped: Boolean = false,
    val neutral: FaceReference? = null,
) : FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(angle) + origin.flatMap(::namesIn)

    override val facesMoved: List<FaceReference> get() = faces

    override val facesRead: List<FaceReference> get() = faces + listOfNotNull(neutral)

    override fun repointing(from: FaceReference, to: FaceReference) =
        copy(faces = faces.map { it.repointed(from, to) }, neutral = neutral?.repointed(from, to))

    override fun without(reference: FeatureReference): DraftFeature? = when (reference) {
        is FeatureReference.Face -> copy(faces = faces - reference.face, neutral = neutral.takeUnless { it == reference.face })
            .takeIf { it.faces.isNotEmpty() }
        else -> this
    }

    override val references: List<FeatureReference> get() = facesRead.map(FeatureReference::Face)
}
