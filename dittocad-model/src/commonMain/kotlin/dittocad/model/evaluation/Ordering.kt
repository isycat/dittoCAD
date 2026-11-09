package dittocad.model.evaluation

import dittocad.model.document.Extent
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetScope

/** How a feature changes the model, which decides its place where dependencies leave a choice. */
private enum class Effect { CREATES, ADDS, INTERSECTS, REMOVES, BLENDS }

// A sketch makes nothing and is solved before any feature applies; it never takes a place among them. A press-pull
// moves a face where the features it depends on left it, with what adds material, before cuts take any away. A blend
// rounds the edges the rest left: after everything else.
private val Feature.effect: Effect
    get() = when (definition.operation) {
        Operation.NewBody -> Effect.CREATES
        null -> when (definition) {
            is FeatureDefinition.PressPull -> Effect.ADDS
            is FeatureDefinition.Blend -> Effect.BLENDS
            else -> Effect.CREATES
        }
        is Operation.Join -> Effect.ADDS
        is Operation.Intersect -> Effect.INTERSECTS
        is Operation.Cut -> Effect.REMOVES
    }

/** The bodies a cut, join or intersection chooses among; null for features that only make bodies. */
internal val Feature.scope: TargetScope? get() = definition.operation?.targets

/** Whether the feature acts on bodies other features made, so its result depends on them. */
internal val Feature.readsBodies: Boolean
    get() = scope != null || definition is FeatureDefinition.PressPull || definition is FeatureDefinition.Blend || link != null ||
        definition is FeatureDefinition.Pattern ||
        (definition as? FeatureDefinition.Extrude)?.extent is Extent.UpToFace

/** The face an extrusion's profile is linked to, if it is. */
internal val Feature.link: FaceLink? get() = ((definition as? FeatureDefinition.Extrude)?.profile as? ProfileDefinition.Face)?.link

/**
 * Features this one reads: the creators of the bodies it lists, those that made and split a face it moves, those that
 * made and split the faces of the edges it blends, and for an extrusion linked to a face, those that made and split
 * that face and the creator of its body.
 */
internal fun Feature.dependencies(): Set<FeatureId> = scope?.include?.map {
    it.creator
}?.toSet().orEmpty() + (definition as? FeatureDefinition.PressPull)?.face?.let(::featuresIn).orEmpty() +
    (definition as? FeatureDefinition.Blend)?.edges?.flatMap { featuresIn(it.first) + featuresIn(it.second) }.orEmpty() +
    link?.let { featuresIn(FaceReference(it.made)) + it.body.creator }.orEmpty() +
    listOfNotNull((definition as? FeatureDefinition.Pattern)?.source) -
    id

/**
 * The order features apply in, and the features caught in a dependency cycle. Dependencies come first; where they
 * leave a choice, lower priority first, then bodies are made before they are added to, added to before they are
 * intersected and intersected before they are cut, so one cut removes material from everything it overlaps and one
 * intersection keeps what everything shares with it, whatever a cut takes away later; the feature id settles only ties between features
 * whose effects commute.
 */
internal fun evaluationOrder(alsoNeeds: (Feature) -> FeatureId?, features: List<Feature>): Pair<List<FeatureId>, List<FeatureId>> {
    val active = features.filterNot { it.suppressed }
    val byId = active.associateBy { it.id }
    val needs = active.associate { feature ->
        feature.id to (feature.dependencies() + listOfNotNull(alsoNeeds(feature))).filter { it in byId && it != feature.id }.toSet()
    }
    // Kahn's order: of the features whose needs are placed, the first by precedence goes next.
    val waiting = needs.mapValuesTo(HashMap()) { it.value.size }
    val neededBy = needs.entries.flatMap { (id, needed) -> needed.map { it to id } }.groupBy({ it.first }, { it.second })
    val ready = Heap(compareBy<Feature>({ it.priority }, { it.effect }, { it.id }))
    active.filter { waiting.getValue(it.id) == 0 }.forEach(ready::push)
    val order = ArrayList<FeatureId>(active.size)
    while (ready.isNotEmpty()) {
        val next = ready.pop()
        order += next.id
        neededBy[next.id].orEmpty().forEach { id ->
            val left = waiting.getValue(id) - 1
            waiting[id] = left
            if (left == 0) ready.push(byId.getValue(id))
        }
    }
    val placed = order.toSet()
    return order to byId.keys.filterNot { it in placed }.sorted()
}

/** A binary heap: the least item by [comparator] taken first, each push and pop costing the logarithm of its size. */
private class Heap<T>(private val comparator: Comparator<T>) {
    private val items = ArrayList<T>()

    fun isNotEmpty(): Boolean = items.isNotEmpty()

    fun push(item: T) {
        items += item
        var child = items.lastIndex
        while (child > 0) {
            val parent = (child - 1) / 2
            if (comparator.compare(items[child], items[parent]) >= 0) break
            swap(child, parent)
            child = parent
        }
    }

    fun pop(): T {
        val least = items.first()
        val last = items.removeAt(items.lastIndex)
        if (items.isNotEmpty()) {
            items[0] = last
            var parent = 0
            while (true) {
                val smallest = listOf(2 * parent + 1, 2 * parent + 2).filter { it < items.size }
                    .minWithOrNull { a, b -> comparator.compare(items[a], items[b]) }
                    ?.takeIf { comparator.compare(items[it], items[parent]) < 0 } ?: break
                swap(parent, smallest)
                parent = smallest
            }
        }
        return least
    }

    private fun swap(a: Int, b: Int) {
        val held = items[a]
        items[a] = items[b]
        items[b] = held
    }
}
