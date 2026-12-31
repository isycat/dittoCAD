package dittocad.model.document

import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.lockedRound

/**
 * The locked element or volume [next] changes from this part, where it changes one (report 487; volumes): an element
 * locked in both whose features or elements, however deep, or whose own place, are not as
 * they were; a volume locked in both that is not as it was, or whose sketches are not. Locking and unlocking change
 * nothing a lock guards, and nor does a rename. An element whose contents alone are locked keeps what it holds, but for
 * edits made with [open], the element open for editing, at or inside it. Null where every locked one is as it was.
 */
fun Part.lockedChanged(next: Part, open: ElementId? = null): LockedThing? = elements.filter { it.locked }.firstOrNull { element ->
    val after = next.elementsById[element.id]
    when {
        after == null -> true
        !after.locked -> false
        else -> guarded(element.id) != next.guarded(element.id)
    }
}?.let { LockedThing.OfElement(id, it.id, it.name) } ?: features.filter { it.locked }.firstOrNull { feature ->
    val after = next.featureOrNull(feature.id)
    when {
        after == null -> true
        !after.locked -> false
        else -> guarded(feature) != next.guarded(after)
    }
}?.let { LockedThing.OfVolume(id, it.id, it.name) } ?: lockedContentsChanged(next, open)

// The element whose locked contents [next] changes from outside it. Deleted or taken apart whole, it guards nothing.
private fun Part.lockedContentsChanged(next: Part, open: ElementId?): LockedThing? = elements.firstOrNull { element ->
    element.contentsLocked && !isWithin(open, element.id) && next.elementsById[element.id]?.contentsLocked == true &&
        contents(element.id) != next.contents(element.id)
}?.let { LockedThing.OfContents(id, it.id, it.name) }

private fun Part.contents(element: ElementId): Pair<List<Element>, List<Feature>> = guarded(element).let { (elements, features) ->
    elements.filter { it.id != element } to features.map { it.copy(name = "", locked = false) }
}

/** What a lock on volume [feature] keeps as it is: the feature but for its name and lock, and the sketches it is made from. */
private fun Part.guarded(feature: Feature): Pair<Feature, List<Feature?>> =
    feature.copy(name = "", locked = false) to feature.definition.sketchesRead.map(::featureOrNull)

/** What a lock on [element] keeps as it is: the element but for its name and lock, and all it holds, however deep. */
private fun Part.guarded(element: ElementId): Pair<List<Element>, List<Feature>> {
    val inside = within(element)
    val elements = elements.filter { it.id in inside }.map { it.copy(name = "", locked = false) }.sortedBy { it.id }
    return elements to features.filter { it.element in inside }.sortedBy { it.id.value }
}

/** The part with [element] locked or, where [locked] is false, unlocked. */
fun Part.locking(element: ElementId, locked: Boolean): Part =
    copy(elements = elements.map { if (it.id == element) it.copy(locked = locked) else it })

/** The part with what [element] holds locked from outside it or, where [locked] is false, unlocked. */
fun Part.lockingContents(element: ElementId, locked: Boolean): Part =
    copy(elements = elements.map { if (it.id == element) it.copy(contentsLocked = locked) else it })

/** Whether [element] is locked, itself or by an element round it. */
fun Part.isLocked(element: ElementId): Boolean = (listOf(element) + ancestors(element)).any { elementsById[it]?.locked == true }

/** The part with volume [feature] locked or, where [locked] is false, unlocked. */
fun Part.locking(feature: FeatureId, locked: Boolean): Part =
    copy(features = features.map { if (it.id == feature) it.copy(locked = locked) else it })

/** Whether volume [feature] is locked, itself or by an element round it. */
fun Part.isLocked(feature: FeatureId): Boolean = featureOrNull(feature)?.let { it.locked || it.element?.let(::isLocked) == true } == true

/**
 * The locked part [next] changes from this document, where it changes one: a part locked
 * in both that holds anything but as it did, or stands anywhere but where it stood. Locking and unlocking it change nothing
 * its lock guards, and nor does a rename. Null where every locked part is as it was.
 */
fun Document.lockedPartChanged(next: Document): LockedThing? = parts.filter { it.locked }.firstOrNull { part ->
    val after = next.partsById[part.id]
    when {
        after == null -> true
        !after.locked -> false
        else -> part.copy(name = "", locked = false) != after.copy(name = "", locked = false) ||
            placesByPart[part.id] != next.placesByPart[part.id]
    }
}?.let { LockedThing.OfPart(it.id, it.name) }

/**
 * What is locked that a link [next] adds would move, [open] the element open for editing in part [active]: a feature in a
 * locked element, or in one whose contents are, or a locked element itself. A link it had before it was locked holds on, as
 * a parameter it reads does; one of a face's own place is held outside the lock. Null where no link added moves such.
 */
fun Document.lockedLinked(next: Document, active: PartId, open: ElementId?): LockedThing? {
    if (next.snapLinks === snapLinks) return null
    val had = snapLinks.toSet()
    return next.snapLinks.filter { it !in had }.firstNotNullOfOrNull { link ->
        val part = partsById[link.handle.part] ?: return@firstNotNullOfOrNull null
        val from = open.takeIf { part.id == active }
        val feature = (link.handle.of as? HandleOwner.Feature)?.let { part.featureOrNull(it.feature) }
        val element = (link.handle.of as? HandleOwner.Element)?.let { part.elementsById[it.element] }
        when {
            feature?.locked == true -> LockedThing.OfVolume(part.id, feature.id, feature.name)
            element?.locked == true -> LockedThing.OfElement(part.id, element.id, element.name)
            else -> part.lockedRound(feature?.element ?: element?.parent, from)?.let(part::element)?.let {
                if (it.locked) LockedThing.OfElement(part.id, it.id, it.name) else LockedThing.OfContents(part.id, it.id, it.name)
            }
        }
    }
}

/** The document with part [part] locked or, where [locked] is false, unlocked. */
fun Document.lockingPart(part: PartId, locked: Boolean): Document = updatingPart(part) { it.copy(locked = locked) }
