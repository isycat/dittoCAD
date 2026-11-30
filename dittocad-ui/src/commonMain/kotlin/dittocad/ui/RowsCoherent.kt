package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.ScopeOrder
import dittocad.model.evaluation.orderOf

/**
 * The rows of level [scope] of this part, evaluated as [evaluation], as the list shows them, [inside] saying which lie
 * inside others; [freeFirst] as [rowsAt] says.
 */
internal fun Part.listedAt(scope: ElementId?, evaluation: Evaluation, inside: RowsInside, freeFirst: Boolean = false): List<Selection> {
    val order = evaluation.orders[scope] ?: orderOf(scope, evaluation)
    return rowsAt(scope, coherent(order, appliedAt(scope, evaluation.order.map(OrderStep::Apply))), inside, freeFirst)
}

/**
 * The rows [applied] in the order [order], that of their level, applies them, listed as coherently as that order
 * allows (owner, 2026-11-20): each row right after the last of what it builds on, never with rows it has nothing to do
 * with between them, and never before anything it applies after for a reason other than how effects rank, nor before a
 * row of a lower priority, so a row the user placed stays where it was put. Where two rows have nothing to do with each
 * other, the order effects rank them in is no dependency, and the list keeps each with what it builds on.
 */
internal fun Part.coherent(order: ScopeOrder?, applied: List<Selection>): List<Selection> {
    if (order == null || applied.size < 2) return applied
    val stepOf = { row: Selection ->
        when (row) {
            is Selection.Feature -> OrderStep.Apply(row.id)
            is Selection.Element -> OrderStep.Include(row.id)
            else -> null
        }
    }
    val at = applied.withIndex().associate { (index, row) -> row to index }
    val rowOfStep = applied.mapNotNull { row -> stepOf(row)?.let { it to row } }.toMap()
    // Every row of the next lower priority stands before a row: a row the user placed keeps its place.
    val byPriority = applied.groupBy(::priorityOf)
    val lower = byPriority.keys.sorted().zipWithNext().associate { (below, above) -> above to byPriority.getValue(below) }
    val needs = applied.associateWith { row ->
        val ordered = stepOf(row)?.let { order.needs[it].orEmpty().mapNotNull(rowOfStep::get) }.orEmpty()
        (ordered + lower[priorityOf(row)].orEmpty()).distinct()
    }
    val waiting = needs.mapValuesTo(HashMap()) { it.value.size }
    val neededBy = needs.entries.flatMap { (row, needed) -> needed.map { it to row } }.groupBy({ it.first }, { it.second })
    // The rows free to go: those released by the row just listed first, the latest on top, else the earliest applied.
    val followers = ArrayDeque<Selection>()
    val free = ArrayDeque(applied.filter { waiting.getValue(it) == 0 })
    val listed = ArrayList<Selection>(applied.size)
    while (listed.size < applied.size) {
        val next = followers.removeLastOrNull() ?: free.removeFirstOrNull() ?: break
        listed += next
        val released = neededBy[next].orEmpty().filter { row -> (waiting.getValue(row) - 1).also { waiting[row] = it } == 0 }
        released.sortedByDescending { at.getValue(it) }.forEach { followers.addLast(it) }
    }
    // A cycle the order broke leaves rows unlisted: they keep their places after the rest.
    return listed + applied.filterNot(listed.toHashSet()::contains)
}
