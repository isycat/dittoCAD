package dittocad.ui

import dittocad.model.document.FeatureDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.makerOf

/**
 * How [selection] opens as an edit context: a part, an element, a sketch, or a feature with a context of its own; null
 * where it has none. A double click on the model or on a row, and Edit on a menu, all open through it (owner report 293).
 */
fun opening(session: Session, selection: Selection): (() -> Unit)? {
    val view = session.view
    val open = view.sketch.feature ?: view.operation
    return when (selection) {
        is Selection.Part -> selection.id.takeIf { !view.inPart || it != session.active }?.let { ({ view.enterPart(it) }) }
        is Selection.Element -> selection.id.takeIf { it != view.editing || open != null }?.let { ({ view.enter(it) }) }
        is Selection.Feature -> when {
            selection.id == open -> null
            session.part.features.firstOrNull { it.id == selection.id }?.definition is SketchFeature ->
                ({ session.openSketch(selection.id) })
            session.hasContext(selection.id) -> ({ view.enter(view.editing, selection.id) })
            else -> null
        }
        else -> null
    }
}

/**
 * What [pick] belongs to, whole, one level up from it: while the document is looked at whole, its part; in a part, the
 * element of the edit context it was made in, else the feature that made it.
 */
fun wholeOf(session: Session, pick: Pick): Selection? {
    val view = session.view
    val face = (pick as? Pick.OnFace)?.key
    if (!view.inPart) return face?.let { Selection.Part(view.drawing.partOf(it.body)) }
    val feature = face?.let { makerOf(it.face.name) } ?: (pick as? Pick.OnDatum)?.feature ?: return null
    return session.part.childOf(view.editing, feature)?.let(Selection::Element) ?: Selection.Feature(feature)
}

/**
 * A double click on [pick] climbs one level (owner report 292): it selects what the pick belongs to, whole, and opens it
 * only where that whole was selected already, before the double click's first click or by it. On nothing, it goes back
 * up one edit context.
 */
fun climb(session: Session, pick: Pick?, before: Selection) {
    val whole = pick?.let { wholeOf(session, it) } ?: return backUp(session)
    if (whole == before || whole == session.view.selection) opening(session, whole)?.invoke() else session.view.select(whole)
}

/** Back up one edit context: out of an operation's, out of the element edited in place, or out of the part. */
private fun backUp(session: Session) {
    val view = session.view
    when {
        !view.inPart -> Unit
        view.operation != null -> view.enter(view.editing)
        else -> view.editing?.let { view.enter(session.part.element(it).parent) } ?: view.enterPart(null)
    }
}

/** What the edit context open stands for as a selection: an operation's own context, else the element edited. */
fun PartView.opened(): Selection = operation?.let(Selection::Feature) ?: editing?.let(Selection::Element) ?: Selection.Empty
