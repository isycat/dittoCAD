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
 * names with the other pieces'. [others], where there are any, move with it by the same distance, each along its own
 * normal, as Move face on several faces picked together moves them (format 110). [rotations] rotate [face] after it
 * moves, where the face cannot be rotated in what made it, as a face split by a cut made after it: an extension or a
 * cut of the face, whatever it adds and cuts. Format 123. [locations] carry [face] whole before it rotates, as its
 * rotations do, where what made it cannot hold them. Format 126.
 */
@Serializable
@SerialName("press-pull")
data class FaceMoveFeature(
    val face: FaceReference,
    val distance: String,
    val body: BodyId? = null,
    val others: List<FaceReference> = emptyList(),
    val rotations: List<FaceRotation> = emptyList(),
    val locations: List<FaceLocation> = emptyList(),
) : FeatureDefinition {

    /** Every face it moves: [face], then [others]. */
    val faces: List<FaceReference> get() = listOf(face) + others

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(distance) + rotations.flatMap { it.namesRead() } +
        locations.flatMap { it.namesRead() }

    override val facesMoved: List<FaceReference> get() = faces

    override val facesRead: List<FaceReference> get() = rotations.flatMap { it.about.faces }

    override fun repointing(from: FaceReference, to: FaceReference) = copy(
        face = face.repointed(from, to),
        others = others.map { it.repointed(from, to) },
        rotations = rotations.map { it.repointing(from, to) },
        locations = locations.map { it.repointing(from, to) },
    )

    /** Without a face it moves: the rest move on, and it goes where that face was its last. */
    override fun without(reference: FeatureReference): FaceMoveFeature? {
        val gone = (reference as? FeatureReference.Face)?.face ?: return this
        val kept = faces.filter { it != gone }
        return when {
            kept.size == faces.size -> copy(
                rotations = rotations.mapNotNull { it.without(reference) },
                locations = locations.mapNotNull { it.without(reference) },
            ).takeIf { it != this } ?: this
            kept.isEmpty() -> null
            else -> copy(face = kept.first(), others = kept.drop(1))
        }
    }
}
