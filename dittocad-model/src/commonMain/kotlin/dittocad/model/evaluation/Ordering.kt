package dittocad.model.evaluation

import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.TargetScope

/** How a feature changes the model, which decides its place where dependencies leave a choice. */
private enum class Effect { CREATES, ADDS, REMOVES }

private val Feature.effect: Effect
    get() = when (val definition = definition) {
        is FeatureDefinition.Code -> Effect.CREATES
        is FeatureDefinition.Extrude -> when (definition.operation) {
            ExtrudeOperation.NewBody -> Effect.CREATES
            is ExtrudeOperation.Join -> Effect.ADDS
            is ExtrudeOperation.Cut -> Effect.REMOVES
        }
    }

private val Feature.scope: TargetScope?
    get() = when (val operation = (definition as? FeatureDefinition.Extrude)?.operation) {
        is ExtrudeOperation.Cut -> operation.targets
        is ExtrudeOperation.Join -> operation.targets
        else -> null
    }

/** Features this one reads: the creators of the bodies it lists. */
internal fun Feature.dependencies(): Set<FeatureId> = scope?.include?.map { it.creator }?.toSet().orEmpty() - id

/**
 * The order features apply in, and the features caught in a dependency cycle. Dependencies come first; where they
 * leave a choice, lower priority first, then bodies are made before they are added to and added to before they are
 * cut, so one cut removes material from everything it overlaps; the feature id settles only ties between features
 * whose effects commute.
 */
internal fun evaluationOrder(features: List<Feature>): Pair<List<FeatureId>, List<FeatureId>> {
    val active = features.filterNot { it.suppressed }.associateBy { it.id }
    val waiting = active.mapValues { (_, feature) -> feature.dependencies().filter { it in active }.toMutableSet() }
    val order = ArrayList<FeatureId>()
    val precedence = compareBy<Feature>({ it.priority }, { it.effect }, { it.id })
    val ready = waiting.filterValues { it.isEmpty() }.keys.map(active::getValue).toMutableList()
    while (ready.isNotEmpty()) {
        val next = ready.minWith(precedence).also { ready.remove(it) }
        order += next.id
        for ((id, needs) in waiting) {
            if (needs.remove(next.id) && needs.isEmpty()) ready += active.getValue(id)
        }
    }
    return order to active.keys.filterNot { it in order }.sorted()
}
