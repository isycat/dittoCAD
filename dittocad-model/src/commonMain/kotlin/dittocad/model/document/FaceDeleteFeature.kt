package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Faces taken out of a solid and the gap they leave closed by the faces round them: a fillet gives back the sharp edge it
 * rounded, a hole or a pocket is filled, a small face closes where the faces round it meet. The solid is changed in
 * place, the edit listed with it. Where [body] is named, only that body's faces go.
 */
@Serializable
@SerialName("delete-faces")
data class FaceDeleteFeature(val faces: List<FaceReference>, val body: BodyId? = null) : FeatureDefinition {
    override fun namesRead(scripts: Frontend?): Set<String> = emptySet()

    override val facesMoved: List<FaceReference> get() = faces

    override fun repointing(from: FaceReference, to: FaceReference) = copy(faces = faces.map { it.repointed(from, to) })

    override fun without(reference: FeatureReference): FaceDeleteFeature? =
        copy(faces = faces.filterNot { (reference as? FeatureReference.Face)?.face == it }).takeIf { it.faces.isNotEmpty() }
}
