package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Face [moved] held to face [held] as [holds] says: parallel to it, at [distance] from it, in its plane, on its axis or
 * touching it; or, where [holds] is a size, a round face [moved] (and [held], the same) held at [distance] across. Each time the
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

    override fun namesRead(scripts: Frontend?): Set<String> = if (holds.sized) namesIn(distance) else emptySet()

    override val facesMoved: List<FaceReference> get() = listOf(moved)

    override val facesRead: List<FaceReference> get() = listOf(held, moved)

    override fun repointing(from: FaceReference, to: FaceReference) =
        copy(held = held.repointed(from, to), moved = moved.repointed(from, to))

    override fun without(reference: FeatureReference): FaceConstraintFeature? =
        takeIf { (reference as? FeatureReference.Face)?.face.let { it != held && it != moved } }
}

/** How a face constraint holds one face to another, by the word it is called; [sized] where it holds to a size it is given. */
@Serializable
enum class FaceConstraintKind(val word: String, val sized: Boolean = false, val single: Boolean = false) {
    @SerialName("parallel")
    PARALLEL("parallel"),

    @SerialName("distance")
    DISTANCE("distance", sized = true),

    @SerialName("coincident")
    COINCIDENT("coincident"),

    /** A round face's axis on another's. */
    @SerialName("concentric")
    CONCENTRIC("concentric"),

    /** A round face touching a flat face or another round face along a line. */
    @SerialName("tangent")
    TANGENT("tangent"),

    /** A round face held at a radius: one face, held and moved alike. */
    @SerialName("radius")
    RADIUS("radius", sized = true, single = true),

    /** A round face held at a diameter: one face, held and moved alike. */
    @SerialName("diameter")
    DIAMETER("diameter", sized = true, single = true),
}
