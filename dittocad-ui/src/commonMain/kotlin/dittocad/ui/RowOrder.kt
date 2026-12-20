package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.ScopeOrder
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.orderOf
import dittocad.model.evaluation.reparentingSketch
import dittocad.model.evaluation.solvedFirst

/**
 * What stands at level [scope] in the elements panel, in its order: the elements and volumes in the order they apply, an
 * element where it is taken in, then those that do not apply, by priority; and among them each row solved before any
 * applies, as a sketch, after what it builds on and before what builds on it (regression case 458).
 */
fun Session.listed(scope: ElementId?): List<Selection> {
    val part = part
    val evaluation = evaluation
    val freeFirst = listings.freeFirst
    val inside = rowsInside()
    return listings.of(part, evaluation, inside, scope) { part.listedAt(scope, evaluation, inside, freeFirst) }
}

/** Where the rows of the part being edited lie inside others ([RowsInside]), made once for the part and its links. */
internal fun Session.rowsInside(): RowsInside = listings.inside(part, document.snapLinks)

/** The rows of level [scope] that [steps], a whole order or one level's, apply or take in, in that order. */
internal fun Part.appliedAt(scope: ElementId?, steps: List<OrderStep>): List<Selection> {
    val childOf = elements.filter { it.parent == scope }.flatMap { child -> within(child.id).map { it to child.id } }.toMap()
    return steps.mapNotNull { step ->
        when (step) {
            is OrderStep.Apply -> featureOrNull(step.feature)?.let { feature ->
                if (feature.element ==
                    scope
                ) {
                    Selection.Feature(step.feature)
                } else {
                    feature.element?.let(childOf::get)?.let(Selection::Element)
                }
            }
            is OrderStep.Include -> elementsById[step.element]?.let { element ->
                if (element.parent == scope) Selection.Element(element.id) else childOf[element.id]?.let(Selection::Element)
            }
        }
    }.distinct()
}

/**
 * The rows of level [scope] in the order the list shows them, [given] as they apply: those then the rest by priority,
 * and each row solved before any applies right after what it builds on, where it builds on nothing there right after
 * the row made just before it, or at the top where [freeFirst], as the user may choose, and before what builds on it, its priority putting it after rows of a lower one; one
 * that lies in another such row, as a sketch in a sketch, right after that one.
 */
internal fun Part.rowsAt(scope: ElementId?, given: List<Selection>, inside: RowsInside, freeFirst: Boolean = false): List<Selection> {
    // What this part solves first is placed below, never as an applied step: an order made for the part as it was, as
    // one whose plane cut before an undo took the cut back, can still hold it, and the row would be listed twice.
    val applied = given.filterNot(::solvedFirst)
    val children = elements.filter { it.parent == scope }
    val childOf = children.flatMap { child -> within(child.id).map { it to child.id } }.toMap()
    val own = features.filter { it.element == scope }
    val (first, volumes) = own.partition { it.solvedFirst }
    val appliedSet = applied.toHashSet()
    val ordered = (
        applied + (
            children.sortedWith(compareBy({ it.priority }, { it.id })).map { Selection.Element(it.id) } +
                volumes.sortedWith(compareBy({ it.priority }, { it.id })).map { Selection.Feature(it.id) }
            ).filterNot { it in appliedSet }
        ).toMutableList()
    val rowOf = { id: FeatureId ->
        featureOrNull(id)?.let { feature ->
            if (feature.element == scope) Selection.Feature(id) else feature.element?.let(childOf::get)?.let(Selection::Element)
        }
    }
    val firstIds = first.mapTo(HashSet()) { it.id }
    if (first.isEmpty()) return ordered
    // A row that takes a place in the order lies inside one solved first as construction held by a sketch's points does:
    // listed under that sketch, a step in, not where the order applies it (decision 6).
    val tucked = volumes.filter { inside[it.id] in firstIds }
    ordered.removeAll(tucked.mapTo(HashSet()) { Selection.Feature(it.id) })
    val nested = first + tucked
    val parentOf = nested.associate { it.id to inside[it.id]?.takeIf(firstIds::contains) }
    val under = nested.groupBy { parentOf[it.id] }.mapValues { (_, rows) -> rows.sortedWith(compareBy({ it.priority }, { it.id })) }
    fun subtree(feature: Feature): List<Feature> = listOf(feature) + under[feature.id].orEmpty().flatMap(::subtree)
    val readers = features.flatMap { reader -> reader.buildsOn().map { it to reader.id } }.groupBy({ it.first }, { it.second })
    under[null].orEmpty().forEach { root ->
        val tree = subtree(root)
        val treeIds = tree.mapTo(HashSet()) { it.id }
        val before = tree.flatMap { readers[it.id].orEmpty() }.filterNot(treeIds::contains).mapNotNull(rowOf)
            .map(ordered::indexOf).filter { it >= 0 }.minOrNull() ?: ordered.size
        // Building on nothing listed, as a sketch on a base plane, it stands where it was made: right after the row made
        // just before it, never past what builds on it (owner, 2026-11-20).
        val after = tree.flatMap { it.buildsOn() }.filterNot(treeIds::contains).mapNotNull(rowOf).map(ordered::indexOf).maxOrNull()
            ?: if (freeFirst) -1 else minOf(madeBefore(root, rowOf, ordered), before - 1)
        val end = maxOf(before, after + 1)
        // Right after what it builds on, past the rows of a lower priority and those solved first of none higher.
        val at = (after + 1 until end).firstOrNull { index ->
            val row = ordered[index]
            val priority = priorityOf(row)
            !(priority < root.priority || (solvedFirst(row) && priority <= root.priority))
        } ?: end
        ordered.addAll(at, tree.map { Selection.Feature(it.id) })
    }
    return ordered
}

// Where in [ordered] the last row made before [feature] stands, by the order features were made; -1 where none was.
private fun Part.madeBefore(feature: Feature, rowOf: (FeatureId) -> Selection?, ordered: List<Selection>): Int {
    val made = featurePlaces[feature.id] ?: -1
    return features.subList(0, maxOf(made, 0)).asReversed().firstNotNullOfOrNull { earlier ->
        rowOf(earlier.id)?.let(ordered::indexOf)?.takeIf { it >= 0 }
    } ?: -1
}

// The priority [item], a volume or an element, stands at.
internal fun Part.priorityOf(item: Selection): Int = when (item) {
    is Selection.Feature -> featureOrNull(item.id)?.priority
    is Selection.Element -> elementsById[item.id]?.priority
    else -> null
} ?: 0

// A sketch, which can lie in another sketch.
internal fun Part.isSketch(item: Selection): Boolean = item is Selection.Feature && featureOrNull(item.id)?.definition is SketchFeature

// A row solved before any feature applies, as a sketch, which takes no place in the order.
internal fun Part.solvedFirst(item: Selection): Boolean = item is Selection.Feature && featureOrNull(item.id)?.solvedFirst == true

/** The level [item] stands at: the element it is in, or the part's own, and the row it lies inside where it does. */
internal fun Part.levelOf(item: Selection, inside: RowsInside): Into? = when (item) {
    is Selection.Feature -> featureOrNull(item.id)?.let { Into(it.element, inside[it.id]) }
    is Selection.Element -> elementsById[item.id]?.let { Into(it.parent) }
    else -> null
}

internal fun Part.withPriority(item: Selection, priority: Int): Part = when (item) {
    is Selection.Feature -> updating(item.id) { it.copy(priority = priority) }
    is Selection.Element -> copy(elements = elements.map { if (it.id == item.id) it.copy(priority = priority) else it })
    else -> this
}

/** The part with each of [order]'s elements and volumes given the priority of its place there. */
internal fun Part.ranked(order: List<Selection>): Part {
    val rank = order.withIndex().associate { (index, item) -> item to index }
    return copy(
        features = features.map { feature -> rank[Selection.Feature(feature.id)]?.let { feature.copy(priority = it) } ?: feature },
        elements = elements.map { element -> rank[Selection.Element(element.id)]?.let { element.copy(priority = it) } ?: element },
    )
}
