package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.Feature
import dittocad.model.document.Part
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.document.targets
import dittocad.model.document.withTargets
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/**
 * Delete on picked [faces] (owner report 309): what made each face stops acting on the volume the face is on, where it
 * acts on other volumes too, as a cut through two blocks stops cutting one; otherwise, that volume its last, or a
 * feature that acts on none, it goes. One change, one undo step.
 */
fun Session.deleteMakersOf(faces: List<FaceKey>) = change(
    faces.groupBy { makerOf(it.face.name) }.entries.fold(part) { next, (maker, picked) ->
        val feature = next.features.firstOrNull { it.id == maker } ?: return@fold next
        val targets = evaluation.targetsOf(maker)?.targets.orEmpty()
        val dropped = targets.filter { target -> picked.any { it.body == target.value } }
        val scope = feature.definition.targets
        if (scope == null || dropped.isEmpty() || dropped.size == targets.size) {
            next.copy(features = next.features - feature)
        } else {
            next.replacing(feature, feature.copy(definition = feature.definition.withTargets(scope.without(dropped, targets))))
        }
    },
)

/** The scope acting on [targets] but [dropped]: listed, the rest listed; inferred, those dropped excluded. */
private fun TargetScope.without(dropped: List<BodyId>, targets: List<BodyId>): TargetScope = when (mode) {
    TargetMode.LISTED -> copy(include = targets - dropped.toSet())
    TargetMode.INFERRED -> copy(exclude = (exclude + dropped).distinct())
}

private fun Part.replacing(old: Feature, new: Feature): Part = copy(features = features.map { if (it == old) new else it })
