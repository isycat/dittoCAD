package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.ScopeOrder
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.reparentingSketch

/**
 * The part with [item] gone to the level [into] names, and into the row it names there: itself where it stands there
 * already; null where it cannot go there, as anything but a sketch into a sketch.
 */
internal fun Part.movedBeside(item: Selection, into: Into, evaluation: Evaluation, inside: RowsInside): Part? {
    val from = levelOf(item, inside) ?: return null
    return when {
        from == into -> this
        from.sketch != into.sketch -> (item as? Selection.Feature)?.takeIf { isSketch(item) }?.let { sketch ->
            reparentingSketch(sketch.id, into.sketch, evaluation)?.let { it.movingInto(item, into.element) ?: it }
        }
        else -> movingInto(item, into.element)
    }
}

/**
 * Why [item] cannot stand where [wanted] lists it at level [scope] of this part: a row it builds on would stand after it,
 * or one that builds on it before it. Null where neither would.
 */
internal fun Part.heldFrom(scope: ElementId?, item: Selection, wanted: List<Selection>, inside: RowsInside): String? {
    val own = featuresIn(item, inside)
    val at = wanted.indexOf(item)
    val rows = { ids: Collection<FeatureId> ->
        ids.filterNot(own::contains).mapNotNull { rowAt(scope, it) }.map { it to wanted.indexOf(it) }
    }
    val built = rows(features.filter { it.id in own }.flatMap { it.buildsOn() }).filter { it.second > at }.minByOrNull { it.second }
    val builders = rows(features.filter { reader -> reader.id !in own && reader.buildsOn().any(own::contains) }.map { it.id })
        .filter { it.second in 0 until at }.maxByOrNull { it.second }
    return built?.let { Language.spoken.comesAfterWhichItBuildsOn(nameOf(item), nameOf(it.first)) }
        ?: builders?.let { Language.spoken.buildsOnSoItComesAfter(nameOf(it.first), nameOf(item)) }
}

/**
 * The features [item] stands for: a feature and the rows lying inside it ([inside]), as a sketch's sketches, or an
 * element's, however deep.
 */
internal fun Part.featuresIn(item: Selection, inside: RowsInside): Set<FeatureId> = when (item) {
    is Selection.Feature -> inside.withInside(setOf(item.id))
    is Selection.Element -> within(item.id).let { inside -> features.filter { it.element in inside }.mapTo(HashSet()) { it.id } }
    else -> emptySet()
}

/** The row of level [scope] that stands for feature [id]: its own, or that of the element holding it there; null for none. */
internal fun Part.rowAt(scope: ElementId?, id: FeatureId): Selection? {
    val level = featureOrNull(id)?.let { it.element ?: return if (scope == null) Selection.Feature(id) else null } ?: return null
    if (level == scope) return Selection.Feature(id)
    // The elements round it, the nearest first: the row is the one just inside [scope].
    val chain = listOf(level) + ancestors(level)
    val at = if (scope == null) chain.size else chain.indexOf(scope)
    return chain.getOrNull(at - 1)?.takeIf { at > 0 }?.let(Selection::Element)
}

/** The name [item], a volume or an element, is listed by, quoted. */
internal fun Part.nameOf(item: Selection): String = when (item) {
    is Selection.Feature -> featureOrNull(item.id)?.name
    is Selection.Element -> elementsById[item.id]?.name
    else -> null
}.orEmpty().let { "\"$it\"" }

/** Whether [candidate], its level [scope] applying as [steps] say, lists that level as [wanted]. */
internal fun Session.shows(
    candidate: Part,
    scope: ElementId?,
    steps: List<OrderStep>,
    wanted: List<Selection>,
    order: ScopeOrder?,
): Boolean {
    // The candidate may hold a sketch moved into another: where rows lie is found for it, once per candidate weighed.
    val inside = if (candidate === part) rowsInside() else RowsInside.of(candidate, document.snapLinks)
    return candidate.rowsAt(scope, candidate.coherent(order, candidate.appliedAt(scope, steps)), inside, listings.freeFirst) == wanted
}

/**
 * [item], which takes no place in the order, put where [wanted] lists it: by its own priority alone where one puts it
 * there, else with the level's rows ranked.
 */
internal fun Session.placeSolvedFirst(moved: Part, scope: ElementId?, item: Selection, wanted: List<Selection>): RowPlace? {
    val applied = evaluation.order.map(OrderStep::Apply)
    val at = wanted.indexOf(item)
    val around = listOfNotNull(wanted.getOrNull(at - 1), wanted.getOrNull(at + 1)).map(moved::priorityOf)
    val placed = (around + around.map { it - 1 } + around.map { it + 1 }).distinct().map { moved.withPriority(item, it) }
        .firstOrNull { shows(it, scope, applied, wanted, evaluation.orders[scope]) }
        ?: moved.ranked(wanted).takeIf { shows(it, scope, applied, wanted, evaluation.orders[scope]) }
    return placed?.takeIf { it != part }?.let(RowPlace::To)
}

/** [item], an element or a volume, put where [wanted] lists it, or held where the order keeps it, saying by what. */
internal fun Session.placeOrdered(moved: Part, scope: ElementId?, item: Selection, wanted: List<Selection>): RowPlace? {
    val (placed, order) = moved.leastRanked(item, wanted, scope, evaluation, placings)
    val ordered = order.steps.mapTo(HashSet(), ::rowOf)
    // As the list shows them, not as they apply.
    val got = placed.coherent(order, order.steps.map(::rowOf)).filter { it in wanted }
    val before = wanted.takeWhile { it != item }.filterTo(HashSet()) { it in ordered }
    val lands = got.takeWhile { it != item }.toSet()
    return when {
        // The rows solved first keep their places among the rest, ranked with them where their priorities alone do not.
        item !in got || lands == before ->
            (
                placed.takeIf {
                    shows(it, scope, order.steps, wanted, order)
                } ?: placed.ranked(wanted)
                ).takeIf { it != part }?.let(RowPlace::To)
        // Kept further down than it was let go: by what it builds on, the nearest above it named.
        (lands - before).isNotEmpty() -> {
            val needed = reached(stepOf(item)) { order.needs[it].orEmpty() }
            val by = got.takeWhile { it != item }.lastOrNull { it in lands - before && stepOf(it) in needed } ?: (lands - before).last()
            RowPlace.Held(Language.spoken.comesAfterWhichItBuildsOn2(placed.nameOf(item), placed.nameOf(by)))
        }
        // Kept further up: by what builds on it, the nearest below it named.
        else -> {
            val by = got.dropWhile { it != item }.firstOrNull { other ->
                other in before - lands && stepOf(item) in reached(stepOf(other)) { order.needs[it].orEmpty() }
            } ?: (before - lands).first()
            RowPlace.Held(Language.spoken.buildsOnSoItComesAfter2(placed.nameOf(by), placed.nameOf(item)))
        }
    }
}

private fun stepOf(item: Selection): OrderStep = when (item) {
    is Selection.Feature -> OrderStep.Apply(item.id)
    is Selection.Element -> OrderStep.Include(item.id)
    else -> error("only volumes and elements are ordered")
}
