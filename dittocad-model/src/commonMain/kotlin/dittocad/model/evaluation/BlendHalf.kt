package dittocad.model.evaluation

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendFork
import dittocad.model.document.BodyId
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId

/**
 * One half of blend [blend] that a cut divided its volume into: the piece of volume [body] the cut's wall [at] bounds,
 * with the blend's [faces] on it, and the [fork] the blend keeps for it, where it keeps one (owner, 2026-11-19).
 */
data class BlendHalf(val blend: FeatureId, val body: BodyId, val at: FaceReference, val faces: List<Face>, val fork: BlendFork?) {
    /** Whether it takes the blend's own size: until it is unlinked. */
    val linked: Boolean get() = fork?.linked != false
}

/**
 * The faces of the piece of this volume that face [at] bounds: the piece holding a face named [at] exactly, as one piece
 * of a face a cut split is, else one holding any of the face [at] names whole; null where none does.
 */
fun Body.shellAt(at: FaceReference): List<Face>? = shells.firstOrNull { shell -> shell.any { it.name.value == at.value } }
    ?: shells.firstOrNull { shell -> shell.any { baseOf(it.name) == at } }

/**
 * The halves of blend [blend] as this evaluation made them: where a cut divided a volume it rounds, one for each piece
 * of that volume holding faces it made, each known by a face that bounds it and no other piece of the volume ([keyOf]).
 * None where it rounds no divided volume.
 */
fun Evaluation.blendHalves(blend: FeatureId, definition: BlendFeature): List<BlendHalf> =
    featureBodies[blend].orEmpty().flatMap { (id, body) ->
        // Its pieces and their faces' names, read where its solid stands.
        val shells = body.solid.shells
        val pieces = shells.indices.map {
            it to shells[it].filter { face -> makerOf(face.name) == blend }
        }.filter { it.second.isNotEmpty() }
        if (pieces.size < 2) return@flatMap emptyList()
        pieces.mapNotNull { (index, faces) ->
            val at = keyOf(shells, index, blend, id) ?: return@mapNotNull null
            BlendHalf(blend, id, at, faces, definition.forks.firstOrNull { it.at == at })
        }
    }

/**
 * What tells piece [index] of [shells], a volume [body] that a cut divided, from every other piece, first by name: a wall
 * of a cut that bounds it alone, named whole; else any face that does, named whole, as the volume's own end; else, where
 * one face of a cutter bounds several pieces, as a round cutter wider than the volume, its own piece of that face, by
 * the piece's name; else a face [blend] made on it. Null only where two pieces hold faces of the very same names.
 */
private fun keyOf(shells: List<List<Face>>, index: Int, blend: FeatureId, body: BodyId): FaceReference? {
    val shell = shells[index]
    val others = shells.filterIndexed { other, _ -> other != index }
    val otherBases = others.flatMapTo(LinkedHashSet()) { other -> other.map { baseOf(it.name) } }
    val otherNames = others.flatMapTo(LinkedHashSet()) { other -> other.map { it.name.value } }
    val bases = shell.map { baseOf(it.name) }.distinct().sortedBy { it.value }.filter { it !in otherBases }
    val names = shell.map { it.name.value }.sorted().filter { it !in otherNames }
    fun cut(name: String) = makerOf(FaceName(name)).let { it != blend && it != body.creator }
    return bases.firstOrNull { cut(it.value) }
        ?: bases.firstOrNull { makerOf(FaceName(it.value)) != blend }
        ?: names.firstOrNull { cut(it) }?.let(::FaceReference)
        ?: names.firstOrNull()?.let(::FaceReference)
}
