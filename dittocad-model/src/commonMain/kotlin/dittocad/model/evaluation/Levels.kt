package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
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
 * anything outside it applies, so a feature inside it could not follow one outside it, and it applies after all of them
 * (owner reports 374, 450). A feature that depends on nothing found, or that acts on whatever its volume meets when it
 * applies, is made where it was asked for.
 */
fun Part.levelFor(definition: FeatureDefinition, asked: ElementId?, evaluation: Evaluation): ElementId? {
    val targets = definition.targets
    if (targets?.mode == TargetMode.INFERRED) return asked
    // A sketch builds on the face it is drawn on, as a feature on the faces it reads, and on its plane or sketch.
    val drawn = (definition as? SketchFeature)?.sketch
    val onFaces = listOfNotNull(drawn?.face, drawn?.faceLink?.let { FaceReference(it.made) })
    val faces = (definition.facesRead + definition.facesMoved + onFaces).map { baseOf(FaceName(it.value)) }.toSet()
    val bodies: Set<BodyId> = definition.bodiesRead.toSet() + targets?.include.orEmpty() + listOfNotNull(definition.repeatedBody) +
        evaluation.bodies.filterValues { body -> body.faces.any { baseOf(it.name) in faces } }.keys
    val read = (definition.sketchesRead + listOfNotNull(definition.repeated, drawn?.on, drawn?.parent)).mapNotNull(::featureOrNull)
    val levels = (features.filter { feature -> evaluation.featureBodies[feature.id]?.keys?.any(bodies::contains) == true } + read)
        .map { it.element }
    return if (levels.isEmpty()) asked else levels.map(::pathTo).reduce(::sharedStart).lastOrNull()
}

/** The elements from the part's own level down to [level], outermost first; empty for the part's own level. */
private fun Part.pathTo(level: ElementId?): List<ElementId> = level?.let { ancestors(it).asReversed() + it }.orEmpty()

private fun sharedStart(one: List<ElementId>, other: List<ElementId>): List<ElementId> =
    one.zip(other).takeWhile { (a, b) -> a == b }.map { it.first }

/** Whether [level] is [around] or inside it; every level is inside the part's own, which is null. */
fun Part.isWithin(level: ElementId?, around: ElementId?): Boolean =
    around == null || level == around || (level != null && around in ancestors(level))
