package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Face [moved] held to face [held] as [holds] says: parallel to it, at [distance] from it, or in its plane. Each time the
 * part is made it measures the two as they are where it stands among the features and turns or moves [moved] by what
 * that takes, nothing added and nothing cut, so it holds through any change made before it. Where [body] is named,
 * only that body's face moves.
 */
@Serializable
@SerialName("face-constraint")
data class FaceConstraintFeature(
    val held: FaceReference,
    val moved: FaceReference,
    val holds: FaceConstraintKind,
    val distance: String = "0 mm",
    val body: BodyId? = null,
) : FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> = if (holds == FaceConstraintKind.DISTANCE) namesIn(distance) else emptySet()

    override val facesMoved: List<FaceReference> get() = listOf(moved)

    override val facesRead: List<FaceReference> get() = listOf(held, moved)

    override fun without(reference: FeatureReference): FaceConstraintFeature? =
        takeIf { (reference as? FeatureReference.Face)?.face.let { it != held && it != moved } }
}

/** How a face constraint holds one face to another, by the word it is called. */
@Serializable
enum class FaceConstraintKind(val word: String) {
    @SerialName("parallel")
    PARALLEL("parallel"),

    @SerialName("distance")
    DISTANCE("distance"),

    @SerialName("coincident")
    COINCIDENT("coincident"),
}
