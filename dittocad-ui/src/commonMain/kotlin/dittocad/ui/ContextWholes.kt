package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.targets
import dittocad.model.evaluation.linkReads
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.wouldCycle
import dittocad.viewport.FaceKey

/**
 * The whole of what is under the pointer that a double click in [feature]'s edit context takes (report 285): every
 * curve joined to the one there, for a path; the volume there, every edge of it, for a blend; null where a double click
 * takes no more than a click.
 */
fun Session.wholeAt(feature: FeatureId, under: Under): Input? {
    val definition = definitionOf(feature) ?: return null
    val whole = under.curve?.takeIf { pathOf(feature) != null }?.let(Input::Chain)
        ?: (definition as? BlendFeature)?.let { bodyAt(under.pick) }?.takeIf { toolOf(it.value) == null }?.let(Input::Volume)
    return acyclic(feature, whole)
}

/**
 * [input], where adding it to [feature] keeps the dependency graph free of cycles: a feature never takes what it made
 * itself or what is made from it (owner, 2026-11-11: every operation respects the dependency graph). Null where adding
 * it would make one; taking away an input it has never does.
 */
internal fun Session.acyclic(feature: FeatureId, input: Input?): Input? = input?.takeIf { candidate ->
    val added = definitionOf(feature)?.let { withInput(it, candidate, on = false) }
    has(feature, candidate) || added == null || !part.wouldCycle(feature, added, document.linkReads(active))
}

/** A body under [pick] an operation can act on: any of the part's but a tool volume. */
internal fun Session.targetAt(pick: Pick?): Input.Target? = when (pick) {
    is Pick.OnFace -> pick.key.body
    is Pick.OnEdge -> pick.key.body
    is Pick.OnVertex -> pick.key.body
    else -> null
}?.takeIf { toolOf(it) == null && !view.drawing.ofAnother(it) }?.let { Input.Target(BodyId(it)) }

/** What a pattern or a mirror [definition] repeats, as a context picks it; null for any other feature. */
internal fun sourceOf(definition: FeatureDefinition): Input.Source? = when (definition) {
    is PatternFeature -> Input.Source(definition.source, definition.body)
    is MirrorFeature -> Input.Source(definition.source, definition.body)
    else -> null
}

/** [definition] repeating [source] instead, where it is a pattern or a mirror; its other choices kept. */
internal fun withSource(definition: FeatureDefinition, source: Input.Source): FeatureDefinition = when (definition) {
    is PatternFeature -> definition.copy(source = source.feature, body = source.body)
    is MirrorFeature -> definition.copy(source = source.feature, body = source.body)
    else -> definition
}

/** Whether face [key] is of what [source] repeats: of its body where it names one, else made by its feature. */
internal fun isOf(source: Input.Source, key: FaceKey): Boolean =
    source.body?.let { key.body == it.value } ?: (makerOf(key.face.name) == source.feature)

/**
 * What a click on [pick] picks for pattern or mirror [feature], [definition], to repeat: the volume of another
 * feature's tool, or a face another feature acted with a tool volume to make, that feature; where the repeat acts on
 * no targets, the body there whole. Null where it picks no source, for an acting repeat's targets to be picked instead.
 */
internal fun Session.repeatInputAt(feature: FeatureId, definition: FeatureDefinition, pick: Pick?): Input.Source? {
    if (definition !is PatternFeature && definition !is MirrorFeature) return null
    val body = bodyAt(pick) ?: return null
    toolOf(body.value)?.let { return it.takeIf { tool -> tool != feature }?.let(Input::Source) }
    if (definition.targets != null) {
        val maker = (pick as? Pick.OnFace)?.key?.face?.name?.let(::makerOf)
        return maker?.takeIf { it != feature && evaluation.tools[it] != null }?.let(Input::Source)
    }
    return body.takeIf { it.creator != feature }?.let { Input.Source(it.creator, it) }
}

/** The body [pick] is on, where it is on one of the part's. */
private fun Session.bodyAt(pick: Pick?): BodyId? = when (pick) {
    is Pick.OnFace -> pick.key.body
    is Pick.OnEdge -> pick.key.body
    is Pick.OnVertex -> pick.key.body
    else -> null
}?.takeIf { !view.drawing.ofAnother(it) }?.let(::BodyId)
