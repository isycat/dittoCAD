package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Rounds or bevels [edges] of the volumes they lie on, every edge round each of [faces], and every edge of each of
 * [bodies]: a fillet of radius [size], or a chamfer [size] back along each face. Each edge is named by the two faces
 * it lies between, so every piece of it those faces share is blended, however the features after them split it; a
 * face and a volume are kept as themselves, so the edges blended follow them as they change (report 287). With [chain],
 * every edge one of them runs on into smoothly is blended with it, round a rounded outline to its corners (report 396);
 * blends saved before format 69 have none. Held [on] some volumes, as each copy Clone for each interaction makes is,
 * only their edges are blended (format 114).
 */
@Serializable
@SerialName("blend")
data class BlendFeature(
    val edges: List<EdgeReference>,
    val size: String,
    val shape: BlendShape = BlendShape.FILLET,
    val faces: List<FaceReference> = emptyList(),
    val bodies: List<BodyId> = emptyList(),
    val chain: Boolean = false,
    val on: List<BodyId> = emptyList(),
) : FeatureDefinition {

    override fun actingOnly(bodies: List<BodyId>): BlendFeature = copy(on = bodies)

    override val heldTo: List<BodyId>? get() = on.takeIf { it.isNotEmpty() }

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(size)

    override fun without(reference: FeatureReference): BlendFeature? = when (reference) {
        is FeatureReference.Edge -> copy(edges = edges - reference.edge)
        is FeatureReference.Face -> copy(faces = faces - reference.face)
        is FeatureReference.Body -> copy(bodies = bodies - reference.body)
    }.takeIf { it.edges.isNotEmpty() || it.faces.isNotEmpty() || it.bodies.isNotEmpty() }

    override val facesRead: List<FaceReference> get() = edges.flatMap { listOf(it.first, it.second) } + faces

    override val bodiesRead: List<BodyId> get() = bodies

    override fun repointing(from: FaceReference, to: FaceReference) =
        copy(edges = edges.map { it.repointed(from, to) }, faces = faces.map { it.repointed(from, to) })

    override val references: List<FeatureReference>
        get() = edges.map(FeatureReference::Edge) + faces.map(FeatureReference::Face) + bodies.map(FeatureReference::Body)
}
