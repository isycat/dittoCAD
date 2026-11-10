package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.relinking
import dittocad.model.evaluation.unlinked

/** Whether [feature] follows other geometry: a sketch, a face or a construction plane. */
fun Session.isLinked(feature: FeatureId): Boolean = has(feature) && part.linksOf(feature).isNotEmpty()

/** Whether [feature] holds what it read through a link that was cut, and can follow it again. */
fun Session.isFrozen(feature: FeatureId): Boolean = has(feature) && part.frozenOf(feature).isNotEmpty()

/** Whether [element], or an element inside it, holds a feature that follows other geometry. */
fun Session.hasLinks(element: ElementId): Boolean = inside(element).any(::isLinked)

/** Whether [feature]'s links can be cut now: what one of them reads is there, to be kept where it is. */
fun Session.canUnlink(feature: FeatureId): Boolean = isLinked(feature) && part.unlinked(feature, evaluation) != null

/** Whether a link of [element]'s, or of an element inside it, can be cut now. */
fun Session.canUnlink(element: ElementId): Boolean = inside(element).any(::canUnlink)

/** Whether a feature of [element]'s, or of an element inside it, holds a cut link it can follow again. */
fun Session.canRelink(element: ElementId): Boolean = inside(element).any(::isFrozen)

private fun Session.has(feature: FeatureId) = part.features.any { it.id == feature }

private fun Session.inside(element: ElementId): List<FeatureId> {
    val within = part.within(element)
    return part.features.filter { it.element in within }.map { it.id }
}

/**
 * Cuts [feature]'s links: it keeps what each reads now, where it is, and no longer follows it. A link whose geometry is
 * gone stays: there is nothing to keep.
 */
fun Session.unlink(feature: FeatureId) {
    part.unlinked(feature, evaluation)?.let(::change)
}

/** Cuts the links of every feature in [element] and the elements inside it, each keeping what it reads now. */
fun Session.unlink(element: ElementId) = change(part.unlinked(element, evaluation))

/** Links [feature] again through every link it was cut from, what it froze dropped. */
fun Session.relink(feature: FeatureId) = change(relinked(part, feature))

/** Links every feature in [element] and the elements inside it again, as [relink] does one. */
fun Session.relink(element: ElementId) = change(inside(element).fold(part, ::relinked))

private fun relinked(part: Part, feature: FeatureId): Part =
    part.frozenOf(feature).fold(part) { next, link -> next.relinking(feature, link) ?: next }
