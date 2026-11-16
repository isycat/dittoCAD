package dittocad.model.evaluation

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.FeatureLink
import dittocad.model.document.Part
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.document.actingAs
import dittocad.model.document.sourceOf

/**
 * What a feature that adds, cuts or intersects clones into, one for each element it acts in (owner report 451): each
 * level, as [levelFor] scopes it, with the bodies it acts on there, the source's level first. Null where it is no such
 * feature, a linked copy, or acts at one level alone.
 */
fun Part.clonesFor(feature: Feature, evaluation: Evaluation): List<Pair<ElementId?, List<BodyId>>>? {
    val operation = feature.definition.operation?.takeIf { it.targets != null } ?: return null
    if (feature.link != null) return null
    val acted = evaluation.featureBodies[feature.id]?.keys.orEmpty().filter { it.creator != feature.id }.sorted()
    val levels = acted.groupBy { body ->
        val alone = feature.definition.withOperation(operation.withTargets(TargetScope(TargetMode.LISTED, listOf(body))))
        levelFor(alone, feature.element, evaluation, feature.id)
    }
    return levels.takeIf { it.size > 1 }?.toList()
}

/**
 * The part with [feature] cloned for each element it acts in: the feature itself acting on its first level's bodies, put there, and
 * a linked copy of it at each other level acting on that level's; every one standing where the feature stood. Null
 * where there is nothing to clone ([clonesFor]). With the ids of all of them, the feature's first.
 */
fun Part.cloningForEach(id: FeatureId, evaluation: Evaluation, nameOf: (Part) -> String): Pair<Part, List<FeatureId>>? {
    val feature = featureOrNull(id) ?: return null
    val clones = clonesFor(feature, evaluation) ?: return null
    val operation = checkNotNull(feature.definition.operation)
    fun acting(bodies: List<BodyId>) = feature.definition.withOperation(operation.withTargets(TargetScope(TargetMode.LISTED, bodies)))
    val (first, firstBodies) = clones.first()
    // Where an element's origin moves what it holds, the feature's own numbers take the difference, so it stays put.
    val by = minus(originOf(feature.element), originOf(first))
    val moved = copy(
        features = features.map {
            if (it.id == id) {
                it.copy(element = first, definition = acting(firstBodies).movedBy(by), placement = it.placement?.movedBy(by))
            } else {
                it
            }
        },
    )
    return clones.drop(1).fold(moved to listOf(id)) { (at, ids), (level, bodies) ->
        val source = at.feature(id)
        val (added, clone) = at.adding(
            nameOf(at),
            source.definition.withOperation(operation.withTargets(TargetScope(TargetMode.LISTED, bodies))),
            element = level,
        )
        added.copy(
            features = added.features.map {
                if (it.id == clone) it.copy(link = FeatureLink(id), suppressed = source.suppressed, placement = source.placement) else it
            },
        ) to ids + clone
    }
}

/**
 * The part with linked copy [feature] unlinked: a feature of its own, keeping the values it was made with and standing
 * where it stood, which was where its source stands; its own numbers take the difference.
 */
fun Part.unlinkingFeature(feature: FeatureId): Part {
    val clone = featureOrNull(feature)?.takeIf { it.link != null } ?: return this
    val made = sourceOf(clone)?.let { source -> actingAs(source.definition, clone.definition) to source.element }
        ?: (clone.definition to clone.element)
    val by = minus(originOf(made.second), originOf(clone.element))
    return copy(
        features = features.map {
            if (it.id == feature) it.copy(link = null, definition = made.first.movedBy(by), placement = it.placement?.movedBy(by)) else it
        },
    )
}

/** Where [level] stands from the part's own origin: its origin and every one round it, added. */
internal fun Part.originOf(level: ElementId?): List<String> = level?.let { listOf(it) + ancestors(it) }.orEmpty()
    .fold(listOf("0 mm", "0 mm", "0 mm")) { at, element -> plus(at, element(element).origin) }

/** [point] less [by], written as lengths. */
internal fun minus(point: List<String>, by: List<String>): List<String> = point.zip(by) { a, b ->
    when {
        isNothing(b) -> a
        isNothing(a) -> "-($b)"
        else -> "$a - ($b)"
    }
}
