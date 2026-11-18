package dittocad.model.document

/**
 * The locked element [next] changes from this part, where it changes one (report 487): an element locked in both whose
 * features or elements, however deep, or whose own place, are not as they were. Locking and unlocking change nothing it
 * guards, and nor does a rename. Null where every locked element is as it was.
 */
fun Part.lockedChanged(next: Part): Element? = elements.filter { it.locked }.firstOrNull { element ->
    val after = next.elementsById[element.id]
    when {
        after == null -> true
        !after.locked -> false
        else -> guarded(element.id) != next.guarded(element.id)
    }
}

/** What a lock on [element] keeps as it is: the element but for its name and lock, and all it holds, however deep. */
private fun Part.guarded(element: ElementId): Pair<List<Element>, List<Feature>> {
    val inside = within(element)
    val elements = elements.filter { it.id in inside }.map { it.copy(name = "", locked = false) }.sortedBy { it.id }
    return elements to features.filter { it.element in inside }.sortedBy { it.id.value }
}

/** The part with [element] locked or, where [locked] is false, unlocked. */
fun Part.locking(element: ElementId, locked: Boolean): Part =
    copy(elements = elements.map { if (it.id == element) it.copy(locked = locked) else it })

/** Whether [element] is locked, itself or by an element round it. */
fun Part.isLocked(element: ElementId): Boolean = (listOf(element) + ancestors(element)).any { elementsById[it]?.locked == true }
