package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature

/**
 * The part with [members] grouped into a new element named [name] (owner report 323), and the new element's id. It is
 * made where they all are: in the innermost element that holds every one of them, or the part. Each member is carried
 * out of the elements between, keeping where it stands and its order, as [dissolving] carries what an element held, and
 * then into the new element at the origin of what holds it. Nothing is redefined: every link, reference and dependency
 * names what it named before, by id. A sketch drawn in a member sketch goes with it.
 */
fun Part.grouping(members: Members, name: String): Pair<Part, ElementId> {
    val top = withEditsOf(topOf(members))
    require(!top.isEmpty) { "nothing to group" }
    val holders = top.elements.map { element(it).parent } + top.features.map { feature(it).element }
    // Each holder and what holds it, out to the part, which is null.
    val chains = holders.map { holder -> if (holder == null) listOf(null) else listOf<ElementId?>(holder) + ancestors(holder) + null }
    val common = chains.first().first { holder -> chains.all { holder in it } }
    val carried = top.elements.fold(this) { part, id -> part.liftingElementTo(id, common) }.let { lifted ->
        top.features.fold(lifted) { part, id -> part.liftingFeatureTo(id, common) }
    }
    val moving = carried.withSketchesIn(top.features)
    // Combine children is on, as for any new element: what
    // is grouped is one solid wherever it meets, its shape as it was.
    val (made, group) = carried.addingElement(name, common)
    val lowest = (
        top.elements.map { id -> made.element(id).priority } + top.features.map { id -> made.feature(id).priority }
        ).min()
    return made.copy(
        elements = made.elements.map {
            when (it.id) {
                group -> it.copy(priority = lowest)
                in top.elements -> it.copy(parent = group, priority = it.priority - lowest)
                else -> it
            }
        },
        features = made.features.map {
            when (it.id) {
                in top.features -> it.copy(element = group, priority = it.priority - lowest)
                in moving -> it.copy(element = group)
                else -> it
            }
        },
    ) to group
}

/**
 * The part with [members] ungrouped (owner report 323), and what came out, to select: each member element is
 * dissolved, what it held put in its place, and each member volume in an element is carried out of it into what holds
 * that, each where it stood. A volume of the part itself has nowhere further out to go and stays. As with grouping,
 * nothing is redefined, so every link and dependency holds.
 */
fun Part.ungrouping(members: Members): Pair<Part, Members> {
    val top = topOf(members)
    val lifting = top.features.filter { feature(it).element != null }
    val lifted = lifting.fold(this) { part, id -> part.liftingFeatureTo(id, part.element(checkNotNull(part.feature(id).element)).parent) }
    val out = Members(
        elements = top.elements.flatMap { id -> elements.filter { it.parent == id }.map { it.id } }.toSet(),
        features = lifting.toSet() + top.elements.flatMap { id -> features.filter { it.element == id }.map { it.id } },
    )
    return top.elements.fold(lifted) { part, id -> part.dissolving(id) } to out
}

/** [members] without those inside a member element, which go with it; ids the part does not have are left out. */
fun Part.topOf(members: Members): Members {
    val known = members.elements.filter { id -> elements.any { it.id == id } }.toSet()
    val inside = { element: ElementId? -> element != null && (listOf(element) + ancestors(element)).any { it in known } }
    return Members(
        elements = known.filterNot { inside(element(it).parent) }.toSet(),
        features = members.features.filter { id -> features.any { it.id == id } && !inside(feature(id).element) }.toSet(),
    )
}

/**
 * [top] with the edits made in place to what it holds: a face moved, turned, drafted or deleted on a volume a member
 * made, which the elements panel shows as part of that volume's row, so they go where it goes. Left behind, an edit would stand outside the new element while
 * what the element holds after it builds on it: a cycle where there was none.
 */
private fun Part.withEditsOf(top: Members): Members {
    val edits = editsOf(heldBy(top))
    return if (edits.isEmpty()) top else topOf(Members(top.elements, top.features + edits))
}

/**
 * The part with every edit made in place to a volume [element] holds, a face moved, turned, drafted or deleted, carried
 * into it where it stands outside, as [withEditsOf] carries them as a group is made (owner report 635).
 */
fun Part.editsBroughtInto(element: ElementId): Part {
    val inside = within(element)
    val edits = editsOf(features.filter { it.element in inside }.map { it.id }.toSet())
    return if (edits.isEmpty()) this else copy(features = features.map { if (it.id in edits) it.copy(element = element) else it })
}

/**
 * The part without the features [gone] and the elements [holders] with all they hold, and without every edit made in
 * place to what goes: a face moved, turned, drafted or deleted on a volume that goes, which the elements panel lists in
 * that volume's row, goes with it rather than standing alone with nothing to edit (owner report 652: Delete on an
 * imported solid left its cut behind, failing).
 */
fun Part.removing(gone: Set<FeatureId>, holders: Set<ElementId> = emptySet()): Part {
    val inside = holders.flatMap(::within).toSet()
    val held = gone + features.filter { it.element in inside }.map { it.id }
    val going = held + editsOf(held)
    return copy(elements = elements.filterNot { it.id in inside }, features = features.filterNot { it.id in going })
}

/**
 * Every edit made in place to what [held] makes, outside it: a feature that moves, turns, drafts or deletes faces each
 * made by one of them, as the elements panel lists it in that volume's row, or by an edit before it, as a turn of a face
 * a cut moved; taken until no more are found.
 */
fun Part.editsOf(held: Set<FeatureId>): Set<FeatureId> = generateSequence(emptySet<FeatureId>()) { found ->
    val reach = held + found
    val more = features.filter { edit ->
        edit.id !in reach && edit.definition.facesMoved.isNotEmpty() &&
            edit.definition.facesMoved.all { face -> makerOf(FaceName(face.value)) in reach }
    }.map { it.id }
    if (more.isEmpty()) null else found + more
}.last()

/** Every feature [top] holds: its features and all its elements hold, however deep. */
private fun Part.heldBy(top: Members): Set<FeatureId> =
    top.features + top.elements.flatMap { element -> features.filter { it.element in within(element) }.map { it.id } }

/** Element [id] carried out of what holds it, one element at a time, until [into] holds it, where it stood. */
private fun Part.liftingElementTo(id: ElementId, into: ElementId?): Part = generateSequence(this) { part ->
    part.element(id).parent?.takeIf { it != into }?.let { part.lifting(it, setOf(id), emptySet()) }
}.last()

/** Volume [id] carried out of what holds it, with the sketches drawn in it, until [into] holds it, where it stood. */
private fun Part.liftingFeatureTo(id: FeatureId, into: ElementId?): Part = generateSequence(this) { part ->
    part.feature(id).element?.takeIf { it != into }?.let { holder -> part.lifting(holder, emptySet(), part.withSketchesIn(setOf(id)) + id) }
}.last()

/**
 * The sketches drawn in any of [sketches], however deep, in the same element as the one each is drawn in: they stand in
 * its frame, so they go where it goes.
 */
private fun Part.withSketchesIn(sketches: Set<FeatureId>): Set<FeatureId> {
    val inside = features.mapNotNull { feature ->
        (feature.definition as? SketchFeature)?.sketch?.parent?.let { parent -> feature to parent }
    }
    return generateSequence(sketches) { found ->
        found + inside.filter { (feature, parent) ->
            parent in found && feature.id !in found && feature.element == features.first { it.id == parent }.element
        }.map { it.first.id }
    }.zipWithNext().first { (before, after) -> before == after }.first - sketches
}

/**
 * The part with [elementIds] and [featureIds], held by element [from], carried into what holds [from], each where it
 * stood: an element held turned and carried as [from] stood it, and its priority added to theirs, so they keep their
 * order at its place. A feature held where [from] stands turned stands so by its own location and rotation where it
 * cannot be carried by its numbers alone.
 */
internal fun Part.lifting(from: ElementId, elementIds: Set<ElementId>, featureIds: Set<FeatureId>): Part {
    val gone = element(from)
    val by = minus(gone.location, gone.origin).takeIf { carry -> carry.any { !isNothing(it) } }
    val turned = gone.rotation.any { !dittocad.model.document.isNothing(it) }
    return copy(
        elements = elements.map { held ->
            if (held.parent == from && held.id in elementIds) held.liftedFrom(gone, by, turned) else held
        },
        features = features.map { held ->
            if (held.element == from && held.id in featureIds) held.liftedFrom(gone, by, turned) else held
        },
    )
}

/** [this], held by [gone], held by what holds it: turned as [gone] stands it where [turned], else carried [by]. */
private fun Element.liftedFrom(gone: Element, by: List<String>?, turned: Boolean): Element {
    val lifted = copy(parent = gone.parent, priority = gone.priority + priority)
    return when {
        turned -> lifted.standingIn(gone)
        else -> lifted.copy(location = by?.let { plus(location, it) } ?: location)
    }
}

/** [this], held by [gone], held by what holds it: turned as [gone] stands it where [turned], else carried [by]. */
private fun Feature.liftedFrom(gone: Element, by: List<String>?, turned: Boolean): Feature {
    val lifted = copy(element = gone.parent, priority = gone.priority + priority)
    return when {
        turned -> lifted.standingIn(gone)
        by == null -> lifted
        else -> lifted.copy(definition = definition.movedBy(by), location = plus(location, by), origin = plus(origin, by))
    }
}
