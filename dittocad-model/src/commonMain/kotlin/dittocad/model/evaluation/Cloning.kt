package dittocad.model.evaluation

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.FeatureLink
import dittocad.model.document.LevelEnd
import dittocad.model.document.Part
import dittocad.model.document.actingAs
import dittocad.model.document.sourceOf

/**
 * What a feature that acts on more than one volume clones into, one for each volume it acts on (owner reports 451,
 * 2026-11-18: an add, cut or intersection, a fillet or a chamfer alike): each volume with the level, as [levelFor]
 * scopes it, its copy acting on it alone is made at; those at the feature's own level first. Null where it is a linked
 * copy, cannot be held to some volumes, or acts on one alone.
 */
fun Part.clonesFor(feature: Feature, evaluation: Evaluation): List<Pair<ElementId?, List<BodyId>>>? {
    if (feature.link != null) return null
    val acted = evaluation.featureBodies[feature.id]?.keys.orEmpty().filter { it.creator != feature.id }.sorted()
    if (acted.size < 2) return null
    return acted.map { body ->
        val alone = feature.definition.actingOnly(listOf(body)) ?: return null
        levelFor(alone, feature.element, evaluation, feature.id) to listOf(body)
    }.sortedBy { (level, _) -> level != feature.element }
}

/**
 * The part with [feature] cloned for each volume it acts on (report 451; geometry never changes, and the copies are
 * instances edited as one): the feature itself acting on the first alone, where it stands, and a linked copy of it,
 * straight after it, acting on each other alone, at that one's level; every one standing where the feature stood,
 * naming what it makes as the feature did. Null where there is nothing to clone ([clonesFor]). With the ids of all of
 * them, the feature's first.
 */
fun Part.cloningForEach(id: FeatureId, evaluation: Evaluation, nameOf: (Part) -> String): Pair<Part, List<FeatureId>>? {
    val feature = featureOrNull(id) ?: return null
    val clones = clonesFor(feature, evaluation) ?: return null
    val (first, firstBodies) = clones.first()
    // Where an element's origin moves what it holds, the feature's own numbers take the difference, so it stays put.
    val by = minus(originOf(feature.element), originOf(first))
    val held = checkNotNull(feature.definition.actingOnly(firstBodies))
    val moved = copy(
        features = features.map {
            if (it.id ==
                id
            ) {
                it.copy(element = first, definition = held.movedBy(by)).shifted(by)
            } else {
                it
            }
        },
    )
    return clones.drop(1).fold(moved to listOf(id)) { (at, ids), (level, bodies) ->
        val source = at.feature(id)
        // Tied with what is last there, never after it as a new cut is: a fillet of a face rounds what the copy makes as well.
        val (added, clone) = at.adding(
            nameOf(at),
            checkNotNull(source.definition.actingOnly(bodies)),
            LevelEnd.of(at, level).priority,
            level,
        )
        val linked = added.feature(clone).copy(
            link = FeatureLink(id),
            suppressed = source.suppressed,
            location = source.location,
            rotation = source.rotation,
            origin = source.origin,
            scale = source.scale,
            mirroredIn = source.mirroredIn,
        )
        // Each copy comes straight after the feature and the copies before it, so it acts when the feature acted:
        // what came after it finds what it made as it found it.
        val others = added.features.filter { it.id != clone }
        val last = added.featurePlaces.getValue(ids.last())
        val after = last + 1 - (if ((added.featurePlaces[clone] ?: last) < last) 1 else 0)
        added.copy(features = others.take(after) + linked + others.drop(after)) to ids + clone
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
            if (it.id == feature) it.copy(link = null, definition = made.first.movedBy(by)).shifted(by) else it
        },
    )
}

/** How far [level] carries what it holds from the part's own origin: each carry, its own and every one round it, added. */
internal fun Part.originOf(level: ElementId?): List<String> = level?.let { listOf(it) + ancestors(it) }.orEmpty()
    .fold(listOf("0 mm", "0 mm", "0 mm")) { at, element -> element(element).let { plus(at, minus(it.location, it.origin)) } }

/** [this] carried [by] with the numbers it makes its volumes by: its location and its origin both, so they stand as they stood. */
internal fun Feature.shifted(by: List<String>): Feature = copy(location = plus(location, by), origin = plus(origin, by))

/** [point] less [by], written as lengths. */
internal fun minus(point: List<String>, by: List<String>): List<String> = point.zip(by) { a, b ->
    when {
        isNothing(b) -> a
        isNothing(a) -> "-($b)"
        else -> "$a - ($b)"
    }
}
