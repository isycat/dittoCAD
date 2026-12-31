package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.isWithin
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey

/*
 * A composite element whose Combine children is on is one normal solid everywhere but in its own edit context: a click,
 * the elements panel and every tool see the solid, never the children it is made of. What made a face of it is still
 * what a drag or a typed size of that face changes, from outside as from inside, unless the element is locked or its
 * contents are. These are the one place that asks.
 */

/**
 * The composite element [body] is seen as one solid of: of the elements holding what made it, the outermost with
 * Combine children on whose edit context is not open, nor any inside it. Null where the body is seen as itself: made
 * at the level open, in a composite open, or in one that keeps its children apart.
 */
fun Session.compositeOf(body: BodyId): ElementId? {
    if (!view.inPart || view.drawing.ofAnother(body.value)) return null
    val made = part.featureOrNull(body.creator)?.element ?: return null
    val open = view.editing
    return (part.ancestors(made).asReversed() + made).firstOrNull { element ->
        part.elementsById[element]?.joined == true && !part.isWithin(open, element)
    }
}

/**
 * [compositeOf] the body [face] lies on, where the composite's children made the face. A face something after the
 * composite made, as the wall of a hole cut through it, is that feature's own to size, as on any normal solid.
 */
fun Session.compositeOf(face: FaceKey): ElementId? = compositeOf(BodyId(face.body))?.takeIf { composite ->
    part.featureOrNull(makerOf(face))?.let { part.isWithin(it.element, composite) } ?: true
}

/**
 * The feature that made [face], whose sizes are the face's to show and set; null where it is locked away in an element
 * not open for editing ([mayChange]).
 */
fun Session.seenMakerOf(face: FaceKey): FeatureId? = ownerOf(face).takeIf { id -> part.featureOrNull(id)?.let(::mayChange) ?: true }

/**
 * The feature [face] is: the blend row that holds it where it is a round of a file's solid, named after the solid
 * ([dittocad.model.evaluation.Evaluation.heldBlends]), else the feature that made it.
 */
fun Session.ownerOf(face: FaceKey): FeatureId = evaluation.heldBlends[face.name] ?: makerOf(face)

/** Whether any of [bodies] is seen as a composite's one solid, so none of its children's numbers is to be offered. */
fun Session.anyInComposite(bodies: Collection<String>): Boolean = bodies.any { compositeOf(BodyId(it)) != null }

/**
 * The feature the inspector shows for [selection], as [featureOf] gives it: for faces, what made them, whose sizes are
 * theirs to set ([seenMakerOf]); none for any other picks on a composite seen as one solid.
 */
fun Session.featureShownFor(selection: Selection): FeatureId? = if (selection is Selection.Faces) {
    selection.faces.map { seenMakerOf(it) }.distinct().singleOrNull()
} else {
    featureOf(selection).takeIf { !picksInComposite(selection) }
}

/** Whether [selection] picks anything on a composite seen as one solid: a face, an edge, a vertex or a body of it. */
fun Session.picksInComposite(selection: Selection): Boolean = anyInComposite(
    when (selection) {
        is Selection.Faces -> selection.faces.map { it.body }
        is Selection.Edges -> selection.edges.map { it.body }
        is Selection.Vertices -> selection.vertices.map { it.body }
        is Selection.Mixed -> selection.faces.map { it.body } + selection.edges.map { it.body } + selection.vertices.map { it.body }
        is Selection.Body -> listOf(selection.id.value)
        is Selection.Bodies -> selection.ids.map { it.value }
        else -> emptyList()
    },
)
