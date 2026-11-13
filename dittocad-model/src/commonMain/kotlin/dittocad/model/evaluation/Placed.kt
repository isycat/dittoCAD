package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/** A step put by priority on the other side of [other] from where dependencies and kinds alone put it: [after] it, or before. */
data class PlacedPast(val other: OrderStep, val after: Boolean)

/**
 * For each step of scope [element] of [part] that the priorities there put on the other side of others from where
 * dependencies and kinds alone would, in [order], those others, the nearest first. Empty while no priority at that level
 * is set. Worked out with the order and kept with it ([Orders]), since it weighs every step against every other.
 */
internal fun scopeFlips(
    part: Part,
    element: ElementId?,
    alsoNeeds: (Feature) -> List<FeatureId>,
    order: ScopeOrder,
): Map<OrderStep, List<OrderStep>> {
    val plain = part.copy(
        features = part.features.map { if (it.element == element && it.priority != 0) it.copy(priority = 0) else it },
        elements = part.elements.map { if (it.parent == element && it.priority != 0) it.copy(priority = 0) else it },
    )
    if (plain == part) return emptyMap()
    val unset = scopeOrder(plain, element, alsoNeeds).steps.withIndex().associate { it.value to it.index }
    val steps = order.steps.filter { it in unset }
    val rank = steps.map { unset.getValue(it) }
    return steps.indices.mapNotNull { i ->
        val past = steps.indices.filter { j -> j != i && (j < i) != (rank[j] < rank[i]) }.sortedBy { j -> if (j < i) i - j else j - i }
        past.takeIf { it.isNotEmpty() }?.let { steps[i] to it.map(steps::get) }
    }.toMap()
}

/** The volumes a step made, changed or acted on, and the box its tool and those volumes lie in. */
internal class Reached(private val bodies: Set<BodyId>, private val box: Aabb?) {
    fun meets(other: Reached): Boolean = bodies.any { it in other.bodies } || (box != null && other.box != null && box.overlaps(other.box))
}

/**
 * Of [flips], each step with the nearest it was put past that shares a volume with it, or whose tool or volumes reach
 * where its own do, as [reachOf] tells them: only there does the place a priority gave it change what either acts on.
 */
internal fun placedPast(
    flips: Map<OrderStep, List<OrderStep>>,
    order: List<OrderStep>,
    reachOf: (OrderStep) -> Reached,
): Map<OrderStep, PlacedPast> {
    if (flips.isEmpty()) return emptyMap()
    val at = order.withIndex().associate { it.value to it.index }
    val reach = HashMap<OrderStep, Reached>()
    val reached = { step: OrderStep -> reach.getOrPut(step) { reachOf(step) } }
    return flips.mapNotNull { (step, past) ->
        past.firstOrNull { reached(step).meets(reached(it)) }?.let { other ->
            step to PlacedPast(other, after = at.getValue(other) < at.getValue(step))
        }
    }.toMap()
}
