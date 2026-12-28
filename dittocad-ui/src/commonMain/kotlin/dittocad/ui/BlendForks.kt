package dittocad.ui

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.BlendFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.BlendHalf
import dittocad.model.evaluation.baseOf
import dittocad.model.evaluation.blendHalves
import dittocad.model.evaluation.shellAt

/*
 * A cut that divides a volume a blend rounds forks the blend (owner, 2026-11-19): under its row, one row for each half,
 * linked to the blend's size until unlinked, each half's handle and size then its own. The blend is never split or
 * rewritten: a half's own size is kept on it, and stays while the half is linked again or the cut is gone.
 */

/** The halves blend [blend] has as the part stands: none where no cut divided a volume it rounds. */
fun Session.blendHalvesOf(blend: FeatureId): List<BlendHalf> {
    val definition = part.featureOrNull(blend)?.definition as? BlendFeature ?: return emptyList()
    return evaluation.blendHalves(blend, definition).sortedBy { it.at.value }
}

/** The faces of [half] as drawn: those of its volume the blend made on it, whatever split them after. */
fun Session.facesOf(half: BlendHalf): Selection.Faces {
    val names = half.faces.mapTo(HashSet()) { baseOf(it.name) }
    val body = half.body.value
    return Selection.Faces(scene.facesOf(body).filter { baseOf(it.name) in names })
}

/** Unlinks [half] of its blend: it keeps the size it had, now its own, which its handle and size then set alone. */
fun Session.unlinkHalf(half: BlendHalf) {
    update(half.blend) { feature ->
        val blend = feature.definition as BlendFeature
        // A half linked again keeps the size it had: unlinked once more, it takes that back.
        feature.copy(definition = blend.unlinking(half.at, half.fork?.size ?: blend.size, half.fork?.second ?: blend.second))
    }
}

/** Links [half] to its blend's size again; the size it had of its own is kept, not lost. */
fun Session.relinkHalf(half: BlendHalf) {
    update(half.blend) { feature -> feature.copy(definition = (feature.definition as BlendFeature).relinking(half.at)) }
}

/** The unlinked half of [blend] that [face] of [body] lies on, by the wall of the cut that bounds it; null for a linked one. */
internal fun halfOf(blend: BlendFeature, body: Body, face: Face): FaceReference? = blend.forks.filter { !it.linked }
    .firstOrNull { fork -> body.shellAt(fork.at)?.any { it.name == face.name } == true }?.at
