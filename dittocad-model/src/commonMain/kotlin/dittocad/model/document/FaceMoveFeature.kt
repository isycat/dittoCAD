package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A face of a body pushed or pulled along its outward normal by [distance], out for a positive distance and in for a
 * negative one: the face itself moves, the faces round it stretching or shrinking to meet it, nothing added and nothing
 * cut, as far as the faces round it allow. [face] names one piece of a
 * face a later feature split, by that piece's own name, or the whole face, by the name all its pieces keep. Where
 * [body] is named, only that body's faces move: an edit of its own on one piece of a split, whose faces share their
 * names with the other pieces'.
 */
@Serializable
@SerialName("press-pull")
data class FaceMoveFeature(val face: FaceReference, val distance: String, val body: BodyId? = null) : FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(distance)

    override val facesMoved: List<FaceReference> get() = listOf(face)

    override fun repointing(from: FaceReference, to: FaceReference) = copy(face = face.repointed(from, to))

    override fun without(reference: FeatureReference): FaceMoveFeature? =
        this.takeIf { (reference as? FeatureReference.Face)?.face != face }
}
