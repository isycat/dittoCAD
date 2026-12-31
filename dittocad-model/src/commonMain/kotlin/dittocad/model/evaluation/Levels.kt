package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FeatureReference
import dittocad.model.document.LoftFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.TargetMode

/**
 * The level of this part a feature defined as [definition] is made at, asked for at level [asked], the element being
 * edited or the part's own when null, with the part evaluated as [evaluation].
 *
 * A feature is scoped as narrowly as what it acts on allows: it goes into the innermost element that holds every feature
 * it depends on, so a fillet of a block's edges goes in with the block, and one of edges two elements share rises to
 * the element holding both. What it depends on is each feature that makes or changes the bodies it reads or acts on,
 * and each feature it reads by name, as a sweep's sketch or a pattern's source; a sketch, the face, plane or sketch it
 * is drawn on: an element is made on its own before
 * anything outside it applies, so a feature inside it could not follow one outside it, and it applies after all of
 * them. A feature that depends on nothing found, or that acts on whatever its volume meets when it
 * applies, is made where it was asked for. For a feature made already, [before], only what applies before it counts.
 * One that acts on a volume a composite element's Combine children made of several goes after that element, which
 * is one solid to what follows it. Nothing asked for outside an element that is locked, or whose contents are, goes in it.
 */
fun Part.levelFor(definition: FeatureDefinition, asked: ElementId?, evaluation: Evaluation, before: FeatureId? = null): ElementId? {
    val targets = definition.targets
    if (targets?.mode == TargetMode.INFERRED) return asked
    // A sketch builds on the face it is drawn on, as a feature on the faces it reads, and on its plane or sketch.
    val drawn = (definition as? SketchFeature)?.sketch
    // An extrusion of a face builds on that face, as a sketch drawn on one does.
    val extruded = ((definition as? ExtrudeFeature)?.profile as? ProfileDefinition.Face)?.link
    // As does a loft on each face it runs through.
    val lofted = (definition as? LoftFeature)?.faceLinksRead.orEmpty()
    val onFaces = listOfNotNull(drawn?.face) +
        (listOfNotNull(drawn?.faceLink, extruded) + lofted).map { FaceReference(it.made) }
    val faces = (definition.facesRead + definition.facesMoved + onFaces).map { baseOf(FaceName(it.value)) }.toSet()
    val named: Set<BodyId> = definition.bodiesRead.toSet() + targets?.include.orEmpty() + listOfNotNull(definition.repeatedBody) +
        evaluation.bodies.filterValues { volume -> volume.solid.faces.any { baseOf(it.name) in faces } }.keys
    // Held to some volumes, it builds on those alone, whatever else the faces it names lie on.
    val bodies = definition.heldTo?.toSet() ?: named
    val read = (definition.sketchesRead + listOfNotNull(definition.repeated, drawn?.on, drawn?.parent)).mapNotNull(::featureOrNull)
    // For a feature made already, [before], only those applying before it.
    val earlier = before?.let { evaluation.order.takeWhile { id -> id != it }.toSet() }
    val acting = features.filter { feature ->
        (earlier == null || feature.id in earlier) && evaluation.featureBodies[feature.id]?.keys?.any(bodies::contains) == true
    }
    val levels = (acting + read)
        .map { it.element }
    if (levels.isEmpty()) return asked
    // A volume a composite's Combine children made of several is there only once the composite is made: what acts on
    // it comes after the composite, as on one normal solid.
    val path = levels.map(::pathTo).reduce(::sharedStart)
    val joining = path.indexOfFirst { element -> evaluation.joins[element].orEmpty().keys.any(bodies::contains) }
    val locked = path.indexOf(lockedRound(path.lastOrNull(), asked))
    return path.take(listOf(joining, locked).filter { it >= 0 }.minOrNull() ?: path.size).lastOrNull()
}

/** The innermost level that holds every one of [levels]: what builds on something at each of them is made there; the part's own, null, for none. */
fun Part.sharedLevel(levels: Collection<ElementId?>): ElementId? = levels.map(::pathTo).reduceOrNull(::sharedStart)?.lastOrNull()

/** The elements from the part's own level down to [level], outermost first; empty for the part's own level. */
private fun Part.pathTo(level: ElementId?): List<ElementId> = level?.let { ancestors(it).asReversed() + it }.orEmpty()

/**
 * The outermost element from the part's own level down to [level] that nothing may change or be made in with [open] open
 * for editing: it is locked, or its contents are, and [open] is neither it nor inside it. Null where there is none.
 */
fun Part.lockedRound(level: ElementId?, open: ElementId?): ElementId? = pathTo(level).firstOrNull { id ->
    element(id).let { it.locked || it.contentsLocked } && !isWithin(open, id)
}

private fun sharedStart(one: List<ElementId>, other: List<ElementId>): List<ElementId> =
    one.zip(other).takeWhile { (a, b) -> a == b }.map { it.first }

/** Whether [level] is [around] or inside it; every level is inside the part's own, which is null. */
fun Part.isWithin(level: ElementId?, around: ElementId?): Boolean =
    around == null || level == around || (level != null && around in ancestors(level))

/**
 * [feature] as one feature per level its references lie at, each restricted to the references there and made at that
 * level as [levelFor] says (regression case 452: a fillet across two elements becomes one in each);
 * one alone where they all lie at one level.
 */
fun Part.byLevel(feature: Feature, evaluation: Evaluation): List<Pair<ElementId?, FeatureDefinition>> {
    val definition = feature.definition
    val references = definition.references
    val only = { kept: Collection<FeatureReference> ->
        references.filterNot(kept::contains).fold<FeatureReference, FeatureDefinition?>(definition) { left, gone -> left?.without(gone) }
    }
    return references.groupBy { levelFor(only(listOf(it)) ?: definition, feature.element, evaluation, feature.id) }
        .mapNotNull { (level, kept) -> only(kept)?.let { level to it } }
}
