package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A flat face turned by [angle] about the straight edge it shares with the face [about], right-handed about the edge
 * run the way the face's own loop runs it: the edge stays where it is, the face leans about it, and the faces round it
 * stretch or shrink to meet it, nothing added and nothing cut. Where [body] is named, only that body's face turns.
 */
@Serializable
@SerialName("turn-face")
data class FaceTurnFeature(val face: FaceReference, val about: FaceReference, val angle: String, val body: BodyId? = null) :
    FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(angle)

    override val facesMoved: List<FaceReference> get() = listOf(face)

    override val facesRead: List<FaceReference> get() = listOf(face, about)

    override fun without(reference: FeatureReference): FaceTurnFeature? =
        takeIf { (reference as? FeatureReference.Face)?.face.let { it != face && it != about } }
}
