package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.evaluation.linksAcrossParts
import dittocad.model.evaluation.partsLinkedFrom

/*
 * Links between parts (CON-08; Model: links): a part whose links hold what it holds to places on other parts is evaluated
 * after them, so its evaluation reads those places where they are now and solves the links as it goes.
 */

/**
 * [parts] in the order they are made: each after the parts its links to other parts read, as far as it can be; parts
 * whose links read each other in their order in the document.
 */
internal fun Document.inLinkOrder(parts: List<IndexedValue<Part>>): List<IndexedValue<Part>> {
    if (!linksAcrossParts) return parts
    val pending = parts.toMutableList()
    val ordered = ArrayList<IndexedValue<Part>>(parts.size)
    while (pending.isNotEmpty()) {
        val waiting = pending.mapTo(HashSet()) { it.value.id }
        val ready = pending.filter { part -> partsLinkedFrom(part.value.id).none { it != part.value.id && it in waiting } }
            .ifEmpty { pending.toList() }
        ordered += ready
        pending -= ready.toSet()
    }
    return ordered
}

/** The links holding what [part] holds as its evaluation reads them: those to other parts as [across] fixes them. */
internal fun Document.linksReadBy(part: PartId, across: Map<SnapLink, SnapLink>): List<SnapLink> =
    snapLinks.filter { it.handle.part == part }.let { links -> if (across.isEmpty()) links else links.map { across[it] ?: it } }
