package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.PartId

/**
 * [this] as shown while [open], an element of [part], is edited in place: that element and the elements it stands in
 * keep their children apart, each its own piece to see and pick, as only that context shows them (owner, 2026-11-18).
 * Everywhere else, as saved.
 */
internal fun Document.apartIn(part: PartId, open: ElementId?): Document {
    if (open == null) return this
    val edited = parts.firstOrNull { it.id == part } ?: return this
    val within = generateSequence(open) { id -> edited.elements.firstOrNull { it.id == id }?.parent }.toSet()
    if (edited.elements.none { it.id in within && it.joined }) return this
    val apart = edited.copy(elements = edited.elements.map { if (it.id in within) it.copy(joined = false) else it })
    return copy(parts = parts.map { if (it.id == part) apart else it })
}
