package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Rounds or bevels [edges] of the volumes they lie on, every edge round each of [faces], and every edge of each of
 * [bodies]: a fillet of radius [size], or a chamfer [size] back along each face. Each edge is named by the two faces
 * it lies between, so every piece of it those faces share is blended, however the features after them split it; a
 * face and a volume are kept as themselves, so the edges blended follow them as they change (report 287).
 */
@Serializable
@SerialName("blend")
data class BlendFeature(
    val edges: List<EdgeReference>,
    val size: String,
    val shape: BlendShape = BlendShape.FILLET,
    val faces: List<FaceReference> = emptyList(),
    val bodies: List<BodyId> = emptyList(),
) : FeatureDefinition
