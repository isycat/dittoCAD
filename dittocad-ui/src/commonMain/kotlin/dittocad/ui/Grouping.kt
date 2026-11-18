package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.Members
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.grouping
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.topOf
import dittocad.model.evaluation.ungrouping
import dittocad.model.evaluation.unreached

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

/** Whether what is selected can be grouped: it picks at least one element or volume of the part, and nothing on the model beside. */
fun Session.canGroup(): Boolean = !view.selection.picksOnModel && !part.topOf(membersOf(view.selection)).isEmpty

/** Whether what is selected can be ungrouped: an element to dissolve, or a volume in an element to carry out of it. */
fun Session.canUngroup(): Boolean = part.topOf(membersOf(view.selection)).let { top ->
    top.elements.isNotEmpty() || top.features.any { part.feature(it).element != null }
}

/**
 * Groups what is selected into a new element (owner report 323), as one change that undo takes back, and selects it
 * with its name to type over. Every member keeps its id, so whatever links to it or depends on it still does. What a
 * member builds on goes into the element with it, as a chamfer's block does, since an element is made from what it holds
 * alone; where that cannot go with it, nothing is grouped and why is said.
 */
fun Session.group() {
    val (grouped, group) = part.grouping(membersOf(view.selection), newElementName())
    val next = withinReach(grouped, group) ?: return refuse(checkNotNull(unreachedProblem(grouped)))
    change(next)
    view.select(Selection.Element(group))
    view.renaming = Selection.Element(group)
}

/**
 * Ungroups what is selected (owner report 323), as one change: each element picked is dissolved, what it held put in its
 * place, and each volume picked is carried out of the element it is in, unless what stays in the element builds on it:
 * then nothing is ungrouped and why is said. What came out is selected. Editing in place
 * inside an element dissolved goes to what held it.
 */
fun Session.ungroup() {
    val members = membersOf(view.selection)
    val (next, out) = part.ungrouping(members)
    unreachedProblem(next)?.let { return refuse(it) }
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
    change(part.removing(top.features, top.elements))
}

/**
 * [moved], the part with rows gone into its element [into], with what they build on at the level around it brought in
 * with them, and what that builds on in turn: an element is made from what it holds alone. So is a feature around it
 * listed before what it holds that builds on nothing but what it holds, as a cut of a volume it holds, which would
 * otherwise have to come both after the element and before what it holds. Null where something they build on cannot go
 * in, being inside another element, or builds on what it would leave.
 */
internal fun Session.withinReach(moved: Part, into: ElementId): Part? {
    val around = moved.element(into).parent
    val inside = moved.within(into)
    return generateSequence(moved) { next ->
        val left = (next.unreached() - part.unreached()).takeIf { it.isNotEmpty() }
        val bringing = left?.let { pairs ->
            pairs.filter { (reader, read) -> next.feature(reader).element in inside && next.feature(read).element == around }
                .map { it.second }.toSet().takeIf { it.size == pairs.map { pair -> pair.second }.toSet().size }
        } ?: actingOnlyWithin(next, around, inside).takeIf { left == null && it.isNotEmpty() } ?: return@generateSequence null
        next.copy(features = next.features.map { if (it.id in bringing) it.copy(element = into) else it })
    }.last().takeIf { unreachedIn(it) == null }
}

/** The features of [part] at the level [around] that build only on what [inside] holds and are listed before some of it. */
private fun actingOnlyWithin(part: Part, around: ElementId?, inside: Set<ElementId>): Set<FeatureId> {
    val held = part.features.filter { it.element in inside }
    val heldIds = held.mapTo(HashSet()) { it.id }
    val last = part.features.indexOfLast { it.element in inside }
    return part.features.withIndex().filter { (at, feature) ->
        at < last && feature.element == around && !feature.suppressed &&
            feature.buildsOn().let { builds -> builds.isNotEmpty() && builds.all { it in heldIds } }
    }.mapTo(HashSet()) { it.value.id }
}
