package dittocad.model.evaluation

import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.TargetScope

/** How a feature changes the model, which decides its place where dependencies leave a choice. */
private enum class Effect { CREATES, ADDS, INTERSECTS, REMOVES }

private val Feature.effect: Effect
    get() = when (val definition = definition) {
        is FeatureDefinition.Code -> Effect.CREATES
        // A sketch makes nothing and is solved before any feature applies; it never takes a place among them.
        is FeatureDefinition.Sketch -> Effect.CREATES
        is FeatureDefinition.Extrude -> when (definition.operation) {
            ExtrudeOperation.NewBody -> Effect.CREATES
            is ExtrudeOperation.Join -> Effect.ADDS
            is ExtrudeOperation.Intersect -> Effect.INTERSECTS
            is ExtrudeOperation.Cut -> Effect.REMOVES
        }
    }

/** The bodies a cut, join or intersection chooses among; null for features that only make bodies. */
internal val Feature.scope: TargetScope?
    get() = when (val operation = (definition as? FeatureDefinition.Extrude)?.operation) {
        is ExtrudeOperation.Cut -> operation.targets
        is ExtrudeOperation.Join -> operation.targets
        is ExtrudeOperation.Intersect -> operation.targets
        else -> null
    }

/** Features this one reads: the creators of the bodies it lists. */
internal fun Feature.dependencies(): Set<FeatureId> = scope?.include?.map { it.creator }?.toSet().orEmpty() - id

/**
 * The order features apply in, and the features caught in a dependency cycle. Dependencies come first; where they
 * leave a choice, lower priority first, then bodies are made before they are added to, added to before they are
 * intersected and intersected before they are cut, so one cut removes material from everything it overlaps and one
 * intersection keeps what everything shares with it, whatever a cut takes away later; the feature id settles only ties between features
 * whose effects commute.
 */
internal fun evaluationOrder(alsoNeeds: (Feature) -> FeatureId?, features: List<Feature>): Pair<List<FeatureId>, List<FeatureId>> {
    val active = features.filterNot { it.suppressed }
    val ids = active.map { it.id }.toSet()
    val needs = active.associate { feature ->
        feature.id to
            (feature.dependencies() + listOfNotNull(alsoNeeds(feature))).filter { it in ids && it != feature.id }
    }
    val precedence = compareBy<Feature>({ it.priority }, { it.effect }, { it.id })
    val order = generateSequence(emptySet<FeatureId>()) { placed ->
        active.filter { it.id !in placed && needs.getValue(it.id).all(placed::contains) }.minWithOrNull(precedence)?.let { placed + it.id }
    }.last()
    return order.toList() to ids.filterNot { it in order }.sorted()
}
