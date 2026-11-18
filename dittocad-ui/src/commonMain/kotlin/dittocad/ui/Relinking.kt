package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.relinking

/** Links [feature] again through every link it was cut from, what it froze dropped. */
fun Session.relink(feature: FeatureId) = change(relinked(part, feature))

/** Links every feature in [element] and the elements inside it again, as [relink] does one. */
fun Session.relink(element: ElementId) = change(inside(element).fold(part, ::relinked))

private fun relinked(part: Part, feature: FeatureId): Part =
    part.frozenOf(feature).fold(part) { next, link -> next.relinking(feature, link) ?: next }

/**
 * Whether what is selected holds a link that can be cut now: a feature that follows a sketch, a face or a plane that
 * is there, or an element with one inside.
 */
internal fun Session.linkedSelection(): Boolean = when (val selection = view.selection) {
    // Being an instance is no link to cut: Make independent makes one a thing of its own.
    is Selection.Feature -> followsLinks(selection.id)
    is Selection.Element -> !isInstance(selection.id) && canUnlink(selection.id)
    is Selection.Body -> copyChoice(selection.id) != null
    else -> false
}

/** Whether what is selected holds a cut link it can follow again: a feature, or an element with one inside. */
internal fun Session.frozenSelection(): Boolean = when (val selection = view.selection) {
    is Selection.Feature -> isFrozen(selection.id)
    is Selection.Element -> canRelink(selection.id)
    else -> false
}
