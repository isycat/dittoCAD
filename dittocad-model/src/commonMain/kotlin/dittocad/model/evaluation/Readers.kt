package dittocad.model.evaluation

import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import dittocad.model.document.sketchLinksOf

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

/**
 * Each feature of this part that builds on one its level does not hold, with that one: a feature in an element is made
 * from what the element holds alone, so a chamfer in an element finds no edge of a volume made outside it. What a
 * feature reads by a link to a face is read from the volumes around its element, and construction geometry and
 * sketches from anywhere, so neither counts.
 */
fun Part.unreached(): Set<Pair<FeatureId, FeatureId>> {
    val byId = features.associateBy { it.id }
    val holds = LinkedHashMap<ElementId, Set<ElementId>>()
    return features.filterNot { it.suppressed }.flatMap { feature ->
        val held = feature.element?.let { holds.getOrPut(it) { within(it) } } ?: return@flatMap emptyList()
        val linked = feature.faceLinks.flatMapTo(LinkedHashSet()) { featuresIn(FaceReference(it.made)) + it.body.creator }
        (feature.dependencies() - linked).filter { read -> byId[read]?.let { it.takesAPlace && it.element !in held } == true }
            .map { feature.id to it }
    }.toSet()
}

/**
 * Every feature [this] one builds on, whether or not it takes a place in the order: what it reads, the makers of the
 * faces it reads by link, the sketches it sweeps, and for a sketch what it lies on, a face's makers, a construction plane
 * or the sketch it lies in (regression case 458: rows are placed by what they build on, whatever they are).
 */
fun Feature.buildsOn(): Set<FeatureId> = reads() + definition.sketchesRead + liesOn()

/**
 * Every feature sketch [sketch] of [part] builds on, its links among them: [buildsOn], and what each link holding one of
 * its points or lines to the model reads, as its holds are solved on those faces and edges (SK-13). The links are
 * looked up by the sketch, never searched for.
 */
fun Document.sketchBuildsOn(part: Part, sketch: FeatureId): Set<FeatureId> =
    part.feature(sketch).buildsOn() + sketchLinksOf(part.id, sketch).flatMap { it.to.reads() }

/** What [this] feature is drawn on: a sketch's face's makers, construction plane or parent sketch; nothing for others. */
private fun Feature.liesOn(): Set<FeatureId> = (definition as? SketchFeature)?.sketch?.let { sketch ->
    sketch.faceLink?.let { featuresIn(FaceReference(it.made)) + it.body.creator }.orEmpty() +
        sketch.face?.let(::featuresIn).orEmpty() + listOfNotNull(sketch.on, sketch.parent)
}.orEmpty()

/** Whether [this] feature is solved or placed before any feature applies, as a sketch is, and so takes no place in the order. */
val Feature.solvedFirst: Boolean get() = !takesAPlace

/**
 * Every feature of this part, not among [gone], that builds on one of [gone], itself or through others ([buildsOn]): what
 * would be left with nothing to build on were [gone] deleted, in the part's order (regression case 652).
 */
fun Part.builtOn(gone: Set<FeatureId>): List<FeatureId> {
    val rest = features.filterNot { it.id in gone }.associate { it.id to it.buildsOn() }
    val found = generateSequence(emptySet<FeatureId>()) { found ->
        val reach = gone + found
        val more = rest.filter { (id, on) -> id !in found && on.any(reach::contains) }.keys
        if (more.isEmpty()) null else found + more
    }.last()
    return features.map { it.id }.filter { it in found }
}
