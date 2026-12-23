package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.RevolveFeature
import dittocad.model.evaluation.changesNothing
import dittocad.model.evaluation.evaluateExpression

/**
 * An operation applied as it was made, [feature], its document [into]: undo's steps past the first [from] made it, with
 * what was [picked] before.
 */
internal class AppliedMaking(val feature: FeatureId, val from: Int, val picked: Selection, val into: Document)

/**
 * The operation [feature] applied, all done in its context undo's steps past the first [from]. Where they brought the
 * document back to where it stood they are none. Where it was just [made] and changes nothing, it is not kept
 * ([droppedMaking]): at once where it is evaluated, else as its evaluation comes.
 */
internal fun Session.appliedOperation(feature: FeatureId, from: Int, picked: Selection, made: Boolean) {
    oneStep.dropIfNothing(from)
    if (!made || historyLength <= from) return
    applied = AppliedMaking(feature, from, picked, document)
    if (!evaluating) droppedMaking()
}

/**
 * Whether what was just applied as it was made changes nothing, before anything else changed: then it is not kept, as if
 * never made: no element, nothing to undo, what there was to redo there again, and what was picked picked again, the
 * heads-up saying so. One whose size a parameter or a link sets is kept, as it acts once that changes. So is a shape with
 * a size, added wholly inside a volume or cutting where nothing is: it is something of its own, to see and move, and
 * the heads-up says that it changes nothing right now.
 */
internal fun Session.droppedMaking(): Boolean {
    val just = applied?.takeIf { it.into === document }
    applied = null
    val feature = just?.let { part.featureOrNull(it.feature) } ?: return false
    val driven = feature.definition.namesRead(null).isNotEmpty() || document.leadingLink(active, feature.id) != null
    if (driven || !evaluation.changesNothing(feature)) return false
    val kind = kindOf(feature)
    val kept = feature.definition.isSizedShape
    if (!kept) {
        undo(historyLength - just.from, forget = true, asTool = true)
        made = null
        making = null
        view.select(just.picked)
    }
    view.announce(if (kept) Language.spoken.changesNothingRightNow(kind) else Language.spoken.nothingToChangeNoMade(kind))
    return !kept
}

/** Whether this is a shape of some size that is added, cuts or intersects: an element to see and move, whatever it meets. */
private val FeatureDefinition.isSizedShape: Boolean get() = operation != null && when (this) {
    is ExtrudeFeature -> extent != Extent.Distance || !isNothing(distance)
    is RevolveFeature -> !isNothing(angle)
    else -> true
}

/** Whether [size] comes to 0, in any unit. */
private fun isNothing(size: String): Boolean = evaluateExpression(size, emptyMap()).valueOrNull()?.value == 0.0
