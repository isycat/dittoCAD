package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.snapLinksOf
import dittocad.model.document.unlinkingSnap
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.unlinked
import dittocad.model.evaluation.unlinkingCopy
import dittocad.model.evaluation.whyNotUnlinkableMirror

/** Whether [feature] follows other geometry: a sketch, a face or a construction plane, or what a handle of it was snapped to. */
fun Session.isLinked(feature: FeatureId): Boolean = has(feature) && (part.linksOf(feature).isNotEmpty() || snapLinked(feature))

private fun Session.snapLinked(feature: FeatureId) = document.snapLinksOf(active, HandleOwner.Feature(feature)).isNotEmpty()

/** Whether [feature] holds what it read through a link that was cut, and can follow it again. */
fun Session.isFrozen(feature: FeatureId): Boolean = has(feature) && part.frozenOf(feature).isNotEmpty()

/** Whether [element] is an instance, or it or an element inside it holds a feature that follows other geometry. */
fun Session.hasLinks(element: ElementId): Boolean = isInstance(element) || inside(element).any(::isLinked)

/** Whether [feature]'s links can be cut now: what one of them reads is there, to be kept where it is. */
fun Session.canUnlink(feature: FeatureId): Boolean =
    snapLinked(feature) || (isLinked(feature) && part.unlinked(feature, evaluation) != null) || unlinkableCopies(feature).isNotEmpty() ||
        part.featureOrNull(feature)?.link != null || part.whyNotUnlinkableMirror(feature) == null

/** Whether [feature] holds a link it follows that can be cut now, being an instance aside, which Make independent ends. */
fun Session.followsLinks(feature: FeatureId): Boolean =
    snapLinked(feature) || (isLinked(feature) && part.unlinked(feature, evaluation) != null) || unlinkableCopies(feature).isNotEmpty() ||
        part.whyNotUnlinkableMirror(feature) == null

/** Whether a link of [element]'s, or of an element inside it, can be cut now. */
fun Session.canUnlink(element: ElementId): Boolean = canUnlinkInstance(element) || inside(element).any(::canUnlink)

/** Whether a feature of [element]'s, or of an element inside it, holds a cut link it can follow again. */
fun Session.canRelink(element: ElementId): Boolean = inside(element).any(::isFrozen)

private fun Session.has(feature: FeatureId) = part.featureOrNull(feature) != null

internal fun Session.inside(element: ElementId): List<FeatureId> {
    val within = part.within(element)
    return part.features.filter { it.element in within }.map { it.id }
}

/**
 * Cuts [feature]'s links: it keeps what each reads now, where it is, and no longer follows it; a pattern's copies each
 * become a feature of their own. A link whose geometry is gone stays: there is nothing to keep.
 */
fun Session.unlink(feature: FeatureId) = changeDocument(
    unsnapped(document.updatingPart(active) { copiesUnlinked(part.unlinked(feature, evaluation) ?: it, listOf(feature)) }, listOf(feature)),
)

/**
 * Cuts the links of every feature in [element] and the elements inside it, each keeping what it reads now; an instance
 * comes to hold a copy of its source of its own.
 */
fun Session.unlink(element: ElementId) = if (isInstance(element)) {
    unlinkInstance(element)
} else {
    changeDocument(
        unsnapped(
            document.updatingPart(active) {
                copiesUnlinked(part.unlinked(element, evaluation), inside(element))
            },
            inside(element),
        ),
    )
}

/** [unlinked] with every copy each pattern among [features] made unlinked into a feature of its own. */
private fun Session.copiesUnlinked(unlinked: Part, features: List<FeatureId>): Part = features.fold(unlinked) { next, pattern ->
    unlinkableCopies(pattern).fold(next) { held, place -> held.unlinkingCopy(pattern, place, evaluation)?.first ?: held }
}

/** [document] without the links made by snapping handles of [features]. */
private fun Session.unsnapped(document: Document, features: List<FeatureId>): Document = features.fold(document) { next, feature ->
    document.snapLinksOf(active, HandleOwner.Feature(feature)).fold(next, Document::unlinkingSnap)
}
