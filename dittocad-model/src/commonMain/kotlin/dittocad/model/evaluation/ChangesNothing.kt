package dittocad.model.evaluation

import dittocad.model.document.BlendFeature
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.Feature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SweepFeature

/**
 * Whether [feature], made with nothing wrong, left the part as it was: no volume made, taken away or changed. Only for
 * what is made to change volumes; a sketch, construction geometry or a script is something of its own. A fillet whose
 * edges meet another's is made together with it, on the volume the other is made on: its faces there are its work.
 */
fun Evaluation.changesNothing(feature: Feature): Boolean {
    if (!feature.actsOnVolumes) return false
    val done = outcomes[feature.id] as? FeatureOutcome.Done ?: return false
    if (done.created.isNotEmpty() || done.removed.isNotEmpty() || problems.any { it.feature == feature.id }) return false
    val at = order.indexOf(feature.id)
    val before = if (at > 0) order.subList(0, at).asReversed() else emptyList()
    return featureBodies[feature.id].orEmpty().all { (id, volume) ->
        before.firstNotNullOfOrNull { featureBodies[it]?.get(id) } == volume &&
            volume.solid.faces.none { it.name.value.startsWith("${feature.id.value}[") }
    }
}

private val Feature.actsOnVolumes: Boolean get() = when (definition) {
    is ExtrudeFeature, is RevolveFeature, is SweepFeature, is LoftFeature, is BlendFeature, is ShellFeature, is DraftFeature,
    is FaceMoveFeature, is FaceDeleteFeature, is PlaneCutFeature, is PatternFeature, is MirrorFeature,
    -> true
    else -> false
}
