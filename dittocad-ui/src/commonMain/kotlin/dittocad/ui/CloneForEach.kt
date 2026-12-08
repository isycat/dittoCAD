package dittocad.ui

import dittocad.model.evaluation.clonesFor
import dittocad.model.evaluation.cloningForEach

/** Whether the one feature selected adds, cuts or intersects in more than one element: what Clone for each interaction takes. */
internal fun Session.clonable(): Boolean {
    val feature = (view.selection as? Selection.Feature)?.let { part.featureOrNull(it.id) } ?: return false
    return part.clonesFor(feature, evaluation) != null
}

/**
 * Clones the one feature selected for each element it acts in (report 451): it goes into the first, acting there alone,
 * and a linked copy of it into each other, acting there alone, an edit of any made on all. One undo step; all of them
 * are selected.
 */
fun Session.cloneForEach() {
    val feature = (view.selection as? Selection.Feature)?.let { part.featureOrNull(it.id) } ?: return
    val (next, made) = part.cloningForEach(feature.id, evaluation) { at -> freeName(feature.name, at.features.map { it.name }) } ?: return
    change(next)
    view.select(rowsOf(made.map(Selection::Feature)))
}

/** What Clone for each interaction is called. */
val CLONE_FOR_EACH_TITLE: String get() = Language.spoken.cloneForEachInteraction()
