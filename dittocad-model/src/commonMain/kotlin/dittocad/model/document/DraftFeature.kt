package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The faces [faces] set at [angle] to the pull for pulling from a mould: each turned about where it crosses the neutral
 * plane, so its body narrows along that plane's normal, or against it where [flipped]. The neutral plane is [plane],
 * which the draft follows: a plane parallel to the model's through a point, a construction plane, pulled along its
 * normal, or a flat face, pulled along the normal pointing out of its solid. A hole widens.
 */
@Serializable
@SerialName("draft")
data class DraftFeature(
    val faces: List<FaceReference>,
    val angle: String = "3 deg",
    val plane: PlaneReference = PlaneReference.Principal(SketchPlane.XY),
    val flipped: Boolean = false,
) : FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> =
        namesIn(angle) + (plane as? PlaneReference.Principal)?.origin?.flatMap(::namesIn).orEmpty()

    override val facesMoved: List<FaceReference> get() = faces

    override val facesRead: List<FaceReference> get() = faces

    override fun repointing(from: FaceReference, to: FaceReference) = copy(faces = faces.map { it.repointed(from, to) })

    override fun relinking(from: FaceLink, to: FaceLink): DraftFeature = copy(plane = plane.relinked(from, to))

    override fun without(reference: FeatureReference): DraftFeature? = when (reference) {
        is FeatureReference.Face -> copy(faces = faces - reference.face).takeIf { it.faces.isNotEmpty() }
        else -> this
    }

    override val references: List<FeatureReference> get() = facesRead.map(FeatureReference::Face)
}
