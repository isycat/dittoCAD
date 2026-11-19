package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * [this] with feature [definition] made by a tool, named [name] in [element], and its id: where it cuts or intersects,
 * each piece it leaves that touches no other is a volume of its own from the start (owner, 2026-11-19).
 */
internal fun Part.made(name: String, definition: FeatureDefinition, element: ElementId?): Pair<Part, FeatureId> {
    val (next, id) = adding(name, definition, element = element)
    if (definition.operation?.splits != true) return next to id
    return next.updating(id) { it.copy(apart = true) } to id
}
