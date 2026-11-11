package dittocad.ui

import dittocad.model.evaluation.Members
import dittocad.model.evaluation.grouping
import dittocad.model.evaluation.topOf
import dittocad.model.evaluation.ungrouping

/**
 * The elements and volumes [selection] picks as grouping takes them: an element, a volume, or several rows of the
 * elements panel; a volume picked on the model stands for the feature that made it.
 */
fun membersOf(selection: Selection): Members = selection.rows.fold(Members()) { members, row ->
    when (row) {
        is Selection.Element -> members.copy(elements = members.elements + row.id)
        is Selection.Feature -> members.copy(features = members.features + row.id)
        is Selection.Body -> members.copy(features = members.features + row.id.creator)
        else -> members
    }
}

/** Whether what is selected can be grouped: it picks at least one element or volume of the part. */
fun Session.canGroup(): Boolean = !part.topOf(membersOf(view.selection)).isEmpty

/** Whether what is selected can be ungrouped: an element to dissolve, or a volume in an element to carry out of it. */
fun Session.canUngroup(): Boolean = part.topOf(membersOf(view.selection)).let { top ->
    top.elements.isNotEmpty() || top.features.any { part.feature(it).element != null }
}

/**
 * Groups what is selected into a new element (owner report 323), as one change that undo takes back, and selects it
 * with its name to type over. Every member keeps its id, so whatever links to it or depends on it still does.
 */
fun Session.group() {
    val (next, group) = part.grouping(membersOf(view.selection), newElementName())
    change(next)
    view.select(Selection.Element(group))
    view.renaming = Selection.Element(group)
}

/**
 * Ungroups what is selected (owner report 323), as one change: each element picked is dissolved, what it held put in its
 * place, and each volume picked is carried out of the element it is in. What came out is selected. Editing in place
 * inside an element dissolved goes to what held it.
 */
fun Session.ungroup() {
    val members = membersOf(view.selection)
    val (next, out) = part.ungrouping(members)
    view.editing?.takeIf { it in part.topOf(members).elements }?.let { view.enter(part.element(it).parent) }
    change(next)
    view.select(rowsOf(out.elements.map(Selection::Element) + out.features.map(Selection::Feature)))
}

/**
 * Deletes [members] and what the elements among them are composed of, as one change; editing in place inside one goes
 * back to what held it.
 */
fun Session.deleteMembers(members: Members) {
    val top = part.topOf(members)
    view.editing?.let { open -> top.elements.firstOrNull { open in part.within(it) } }?.let { view.enter(part.element(it).parent) }
    val gone = top.elements.flatMap { part.within(it) }.toSet()
    val features = part.features.filterNot { it.element in gone || it.id in top.features }
    change(part.copy(elements = part.elements.filterNot { it.id in gone }, features = features))
}
