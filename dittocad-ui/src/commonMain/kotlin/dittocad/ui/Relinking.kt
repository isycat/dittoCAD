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
