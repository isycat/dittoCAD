package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/** The first of [base], "[base] 2", "[base] 3" and on that none of [taken] is. */
fun freeName(base: String, taken: Collection<String>): String =
    generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it !in taken }

/** Makes an empty element in the element being edited, and opens it for editing in place. */
fun Session.newElement() {
    val (next, id) = document.addingElement(freeName(ELEMENT, document.elements.map { it.name }), view.editing)
    change(next)
    view.enter(id)
}

/**
 * Makes [feature] an element of its own where it was, and selects that element. The element is named for itself, not
 * after the feature: nothing in an element is its primary part.
 */
fun Session.makeElementOf(feature: FeatureId) {
    val made = document.feature(feature)
    val (next, id) = document.addingElement(freeName(ELEMENT, document.elements.map { it.name }), made.element)
    change(next.updating(feature) { it.copy(element = id) })
    view.select(Selection.Element(id))
}

fun Session.renameElement(element: ElementId, name: String) =
    change(document.copy(elements = document.elements.map { if (it.id == element) it.copy(name = name) else it }))

/** Removes [element] and what it is composed of; editing in place inside it goes back to where it was. */
fun Session.deleteElement(element: ElementId) {
    if (view.editing?.let { it in document.within(element) } == true) view.enter(document.element(element).parent)
    change(document.removingElement(element))
}

/** The bodies made inside [element]: by its features and those of the elements in it. */
fun Session.bodiesMadeIn(element: ElementId): Set<BodyId> {
    val inside = document.within(element)
    return scene.bodies.map {
        BodyId(it.id)
    }.filter { body -> document.features.firstOrNull { it.id == body.creator }?.element in inside }.toSet()
}

/** Whether [feature] is in [element] or in an element inside it; every feature is in the part, which is null. */
fun Document.isIn(feature: FeatureId, element: ElementId?): Boolean =
    element == null || features.firstOrNull { it.id == feature }?.element?.let { it in within(element) } == true

/** Whether the viewport lets [face] be picked while [element] is edited: it was made inside the element. */
fun Document.reaches(face: FaceKey, element: ElementId?): Boolean = isIn(makerOf(face.face.name), element)

/**
 * The element of [scope] that [feature] is inside, however deep: what opening it from [scope] opens. Null when
 * [feature] is one of [scope]'s own.
 */
fun Document.childOf(scope: ElementId?, feature: FeatureId): ElementId? {
    val from = features.firstOrNull { it.id == feature }?.element ?: return null
    return (listOf(from) + ancestors(from)).firstOrNull { element(it).parent == scope }
}

private const val ELEMENT = "element"
