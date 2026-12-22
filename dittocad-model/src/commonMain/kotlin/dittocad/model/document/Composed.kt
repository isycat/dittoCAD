package dittocad.model.document

/**
 * Whether what is in which element is known to be the same in this part and in [other], edited from one another: every
 * feature in the same element, and every element in the same one. No feature is asked.
 */
fun Part.composedAs(other: Part): Boolean {
    if (features !== other.features && members !== other.members) return false
    if (elements === other.elements) return true
    return elements.size == other.elements.size && elements.indices.all { elements[it].standsAs(other.elements[it]) }
}

private fun Element.standsAs(other: Element) = this === other || (id == other.id && parent == other.parent && link == other.link)
