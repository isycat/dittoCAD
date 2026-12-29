package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.elementMaking
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/** The first of [base], "[base] 2", "[base] 3" and on that none of [taken] is. */
fun freeName(base: String, taken: Collection<String>): String =
    generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it !in taken }

/**
 * Makes an empty element, "element 1" or the next number free, in the element being edited, beside what is there, and
 * selects it with its name to type over, folded as every element starts.
 */
fun Session.newElement() {
    val (next, id) = part.addingElement(newElementName(), view.editing)
    change(next)
    view.select(Selection.Element(id))
    view.renaming = Selection.Element(id)
}

/**
 * Makes [feature] an element of its own where it was, and selects that element. The element is named for itself, not
 * after the feature: nothing in an element is its primary part. What the feature builds on goes into the element with it.
 */
fun Session.makeElementOf(feature: FeatureId) {
    val made = part.feature(feature)
    val (added, id) = part.addingElement(freeName(ELEMENT, part.elements.map { it.name }), made.element)
    val alone = added.updating(feature) { it.copy(element = id) }
    change(withinReach(alone, id) ?: return refuse(checkNotNull(unreachedProblem(alone))))
    view.select(Selection.Element(id))
}

fun Session.renameElement(element: ElementId, name: String) =
    change(part.copy(elements = part.elements.map { if (it.id == element) it.copy(name = name) else it }))

/**
 * Removes [element] and what it is composed of, with the edits made in place to its volumes wherever they stand (report
 * 652); editing in place inside it goes back to where it was. Where other features build on it, it asks first.
 */
fun Session.deleteElement(element: ElementId) = deleteAsking(emptySet(), setOf(element))

/** The bodies made inside [element]: by its features and those of the elements in it. */
fun Session.bodiesMadeIn(element: ElementId): Set<BodyId> {
    val inside = part.within(element)
    return scene.bodies.map {
        BodyId(it.id)
    }.filter { body -> part.elementMaking(body) in inside }.toSet()
}

/** Whether [feature] is in [element] or in an element inside it; every feature is in the part, which is null. */
fun Part.isIn(feature: FeatureId, element: ElementId?): Boolean =
    element == null || featureOrNull(feature)?.element?.let { it in within(element) } == true

/** Whether the viewport lets [face] be picked while [element] is edited: it was made inside the element. */
fun Part.reaches(face: FaceKey, element: ElementId?): Boolean = element == null || isIn(makerOf(face), element)

/**
 * The element of [scope] that [feature] is inside, however deep: what opening it from [scope] opens. Null when
 * [feature] is one of [scope]'s own.
 */
fun Part.childOf(scope: ElementId?, feature: FeatureId): ElementId? {
    val from = featureOrNull(feature)?.element ?: return null
    return (listOf(from) + ancestors(from)).firstOrNull { element(it).parent == scope }
}

internal const val ELEMENT = "element"

/** What a part, an assembly and a drawing are called at the right of their rows. */
internal const val PART_KIND = "part"
internal const val ASSEMBLY_KIND = "assembly"
internal const val DRAWING_KIND = "drawing"

/** Whether [feature] cuts, adds or intersects: an operation, which has a tool volume of its own. */
fun Part.isOperation(feature: FeatureId): Boolean = featureOrNull(feature)?.definition?.operation.let {
    it is Operation.Cut || it is Operation.Add || it is Operation.Intersect
}
