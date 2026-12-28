package dittocad.model.document

import dittocad.code.Frontend
import dittocad.kernel.blend.BlendCorner
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Rounds or bevels [edges] of the volumes they lie on, every edge round each of [faces], and every edge of each of
 * [bodies]: a fillet of radius [size], or a chamfer [size] back along each face. Each edge is named by the two faces
 * it lies between, so every piece of it those faces share is blended, however the features after them split it; a
 * face and a volume are kept as themselves, so the edges blended follow them as they change (report 287). Edges that run
 * on smoothly are named each, as "Select tangent edges" picks them: no blend holds a setting for them (owner,
 * 2026-11-20). [tangentFromOldFile] is read only from files before format 134, which kept such a switch, and is
 * written out as the edges it took as the file opens ([dittocad.model.evaluation.Upgrades]). Held [on] some volumes, as each copy Clone for each interaction makes is,
 * only their edges are blended (format 114). Each of [chains] is a chain of linked edges picked whole, as a double click
 * picks a loop: blended as the chain is on the volume the features before the blend leave, so a feature put before it,
 * as a corner round, adds the edges it makes to the chain, as picking the chain then would have (report 642, format 119).
 * Each of [forks] is one half of it a cut divided (format 129): linked, it takes [size]; unlinked, a size of its own.
 * A chamfer stores two distances, never an angle: [size] back along the face [along] and [second] back along the other
 * face at each edge, [second] equal to [size] where it is blank; where [along] names no face of an edge, the face whose
 * name sorts first takes [size] (format 139). A fillet has a radius alone.
 */
@Serializable
@SerialName("blend")
data class BlendFeature(
    val edges: List<EdgeReference>,
    val size: String,
    val shape: BlendShape = BlendShape.FILLET,
    val faces: List<FaceReference> = emptyList(),
    val bodies: List<BodyId> = emptyList(),
    @SerialName("chain") internal val tangentFromOldFile: Boolean = false,
    val on: List<BodyId> = emptyList(),
    val chains: List<EdgeChain> = emptyList(),
    val forks: List<BlendFork> = emptyList(),
    val second: String = "",
    val along: FaceReference? = null,
    @Serializable(with = BlendCornerName::class) val corner: BlendCorner = BlendCorner.TOOL_ACCURATE,
) : FeatureDefinition {

    /** Its second distance on the half [at] bounds, where it is a chamfer's: the one on the other face, [size] where it names none. */
    fun secondAt(at: FaceReference?): String = (forks.firstOrNull { it.at == at && !it.linked }?.second ?: second).ifBlank { sizeAt(at) }

    /** Whether it names a second distance of its own: its two distances are two expressions, equal or not. */
    val hasSecond: Boolean get() = second.isNotBlank()

    /** Its size on the half of it [at] bounds: that half's own, where it is unlinked, else its own [size]. */
    fun sizeAt(at: FaceReference?): String = forks.firstOrNull { it.at == at && !it.linked }?.size ?: size

    /** It with the half [at] bounds given [size] of its own, unlinked; any other half is left as it was. */
    fun unlinking(at: FaceReference, size: String = sizeAt(at), second: String = this.second): BlendFeature =
        copy(forks = forks.filter { it.at != at } + BlendFork(at, size, linked = false, second = second))

    /** It with the half [at] bounds linked again to its own size: the size that half had is kept, not lost. */
    fun relinking(at: FaceReference): BlendFeature = copy(forks = forks.map { if (it.at == at) it.copy(linked = true) else it })

    /** Every edge it names: those picked alone and those of its chains as they were picked. */
    val edgesNamed: List<EdgeReference> get() = edges + chains.flatMap { it.edges }

    /** Whether it acts on nothing: no edge, chain, face or volume. */
    val isEmpty: Boolean get() = edges.isEmpty() && chains.isEmpty() && faces.isEmpty() && bodies.isEmpty()

    override fun actingOnly(bodies: List<BodyId>): BlendFeature = copy(on = bodies)

    override val heldTo: List<BodyId>? get() = on.takeIf { it.isNotEmpty() }

    override fun namesRead(scripts: Frontend?): Set<String> =
        namesIn(size) + namesIn(second) + forks.flatMap { namesIn(it.size) + namesIn(it.second) }

    // A chain without the face it keeps to is no chain: its edges are kept, each alone.
    override fun without(reference: FeatureReference): BlendFeature? = when (reference) {
        is FeatureReference.Edge -> copy(
            edges = edges.filterNot { it.isOneOf(reference.edge) },
            chains = chains.map { chain -> chain.copy(edges = chain.edges.filterNot { it.isOneOf(reference.edge) }) }
                .filter { it.edges.isNotEmpty() },
        )
        is FeatureReference.Face -> {
            val (kept, broken) = chains.partition { it.along != reference.face }
            copy(
                faces = faces - reference.face,
                edges = (edges + broken.flatMap { it.edges }).distinct(),
                chains = kept,
                along = along.takeUnless { it == reference.face },
            )
        }
        is FeatureReference.Body -> copy(bodies = bodies - reference.body)
    }.takeUnless { it.isEmpty }

    override val facesRead: List<FaceReference>
        get() = edgesNamed.flatMap { listOf(it.first, it.second) } + chains.map { it.along } + faces

    override val bodiesRead: List<BodyId> get() = bodies

    override fun repointing(from: FaceReference, to: FaceReference) = copy(
        edges = edges.map { it.repointed(from, to) },
        faces = faces.map { it.repointed(from, to) },
        forks = forks.map { it.copy(at = it.at.repointed(from, to)) },
        along = along?.repointed(from, to),
        chains = chains.map { chain -> EdgeChain(chain.edges.map { it.repointed(from, to) }, chain.along.repointed(from, to)) },
    )

    override val references: List<FeatureReference>
        get() = edgesNamed.distinct().map(FeatureReference::Edge) + faces.map(FeatureReference::Face) + bodies.map(FeatureReference::Body)
}

internal object BlendCornerName : KSerializer<BlendCorner> {
    override val descriptor = PrimitiveSerialDescriptor("dittocad.BlendCorner", PrimitiveKind.STRING)

    private val BlendCorner.word: String
        get() = when (this) {
            BlendCorner.TOOL_ACCURATE -> "tool-accurate"
            BlendCorner.EVEN -> "even"
        }

    override fun serialize(encoder: Encoder, value: BlendCorner) = encoder.encodeString(value.word)

    override fun deserialize(decoder: Decoder): BlendCorner {
        val word = decoder.decodeString()
        return BlendCorner.entries.firstOrNull { it.word == word } ?: throw SerializationException("Unknown blend corner '$word'")
    }
}

/**
 * A chain of linked edges picked whole ([dittocad.kernel.topology.EdgeChains.chainOf]): its [edges] as they were
 * picked, the one it was found from first, and the face [along] whose plane it keeps to through its corners. It is found again from
 * those of its edges the volume still has, the first of them first, so it takes in edges made since and leaves out
 * those gone.
 */
@Serializable
data class EdgeChain(val edges: List<EdgeReference>, val along: FaceReference)

/**
 * One half of a blend that a cut divided the volume it rounds into (owner, 2026-11-19): the piece of that volume the
 * cut's wall [at] bounds, and no other half does. The blend is never split or rewritten for it: [linked], the half takes
 * the blend's own size, as before the cut; unlinked, its own [size], which is kept while it is linked again, so nothing
 * is lost. Where no such piece is there, as when the cut is gone, it does nothing and stays, holding its size.
 */
@Serializable
data class BlendFork(val at: FaceReference, val size: String, val linked: Boolean = true, val second: String = "")

/**
 * Whether this is among the edges [taken] names: the same edge, or, where [taken] says no point, any edge between the
 * same two faces, as taking away a round between them takes every edge of it.
 */
fun EdgeReference.isOneOf(taken: EdgeReference): Boolean =
    this == taken || (taken.near == null && first == taken.first && second == taken.second)
