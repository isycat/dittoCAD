package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.evaluation.dissolving

/**
 * Dissolves [element]: what it holds goes in its place in what holds it, each where it stood, as one change that undo
 * takes back. Editing in place inside it goes to what held it; what it held is selected no more than it was.
 */
fun Session.dissolve(element: ElementId) {
    val held = part.element(element).parent
    if (view.editing == element) view.enter(held)
    change(part.dissolving(element))
}
