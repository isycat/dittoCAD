package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.orderOf

/** How a row stands to the one selected in the elements panel, in the dependency graph. */
enum class RowRelation {
    /** The selected row builds on it, directly or through others: it comes first whatever the priorities. */
    BUILT_ON,

    /** It builds on the selected row, directly or through others: it comes after it whatever the priorities. */
    BUILDS_ON,
}

/**
 * How each row at level [scope] stands to the one row selected there, an element or a volume: what it builds on and what
 * builds on it, as the order of that level decides them. Empty where no one row of that level is selected.
 */
fun Session.relations(scope: ElementId?): Map<Selection, RowRelation> {
    val selected = view.selection.rows.singleOrNull()
    val step = when (selected) {
        is Selection.Feature -> part.featureOrNull(selected.id)?.takeIf { it.element == scope }?.let { OrderStep.Apply(it.id) }
        is Selection.Element -> part.elementsById[selected.id]?.takeIf { it.parent == scope }?.let { OrderStep.Include(it.id) }
        else -> null
    } ?: return emptyMap()
    val needs = part.orderOf(scope, evaluation).needs
    val neededBy = needs.entries.flatMap { (other, needed) -> needed.map { it to other } }.groupBy({ it.first }, { it.second })
    return reached(step) { needs[it].orEmpty() }.associate { rowOf(it) to RowRelation.BUILT_ON } +
        reached(step) { neededBy[it].orEmpty() }.associate { rowOf(it) to RowRelation.BUILDS_ON }
}

/** Every step reached from [start] by [next], [start] itself not among them unless a cycle leads back to it. */
internal fun reached(start: OrderStep, next: (OrderStep) -> Collection<OrderStep>): Set<OrderStep> {
    val seen = HashSet<OrderStep>()
    val pending = ArrayDeque(next(start))
    while (pending.isNotEmpty()) pending.removeLast().takeIf(seen::add)?.let { pending += next(it) }
    return seen
}

/** The row standing for [step]. */
internal fun rowOf(step: OrderStep): Selection = when (step) {
    is OrderStep.Apply -> Selection.Feature(step.feature)
    is OrderStep.Include -> Selection.Element(step.element)
}
