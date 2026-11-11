package dittocad.model.evaluation

import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * Whether [feature] of this part, defined as [definition] instead, would read a feature that reads it, itself or
 * through others, [links] (what features read through links made by snapping) among what they read: a cycle in the
 * dependency graph, which no order can evaluate. An edit that would make one is never offered (owner, 2026-11-11: every
 * operation respects the dependency graph).
 */
fun Part.wouldCycle(feature: FeatureId, definition: FeatureDefinition, links: Map<FeatureId, Set<FeatureId>> = emptyMap()): Boolean {
    val edited = featureOrNull(feature) ?: return false
    return (edited.copy(definition = definition).reads() + links[feature].orEmpty()).any(readersOf(feature, links)::contains)
}

/**
 * Whether a link made by snapping that holds a number of [feature] of this part, reaching a place that reads [reads],
 * would read what reads [feature], [links] as they stand: a cycle, as a feature reading what reads it is.
 */
fun Part.linkWouldCycle(feature: FeatureId, reads: Set<FeatureId>, links: Map<FeatureId, Set<FeatureId>> = emptyMap()): Boolean =
    reads.any(readersOf(feature, links)::contains)

/** [feature] and every feature of this part that reads it, itself or through others, [links] among what they read. */
private fun Part.readersOf(feature: FeatureId, links: Map<FeatureId, Set<FeatureId>>): Set<FeatureId> {
    val reads = features.associate { it.id to it.reads() + links[it.id].orEmpty() }
    return generateSequence(setOf(feature)) { found ->
        found + reads.filterValues { it.any(found::contains) }.keys
    }.zipWithNext().first { (before, after) -> before == after }.first
}

/** What [this] feature reads: its dependencies and the makers of every face it reads by link, as one it runs up to. */
private fun Feature.reads(): Set<FeatureId> = dependencies() + faceLinks.flatMap { featuresIn(FaceReference(it.made)) + it.body.creator }
