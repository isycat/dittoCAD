package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part

/**
 * The level of this part a feature defined as [definition] is made at, asked for at level [asked], the element being
 * edited or the part's own when null, with the part evaluated as [evaluation].
 *
 * A feature that changes bodies where they stand, a blend, a shell, a draft, a face move, applies after what already
 * acts on them (owner report 374). An element is made on its own before anything outside it applies, so a feature inside
 * it cannot follow one outside it that acts on the same body, as a shell at the part's level of a block an element
 * holds. Such a feature is made at the outermost level a feature acting on its bodies stands at, unless [asked] is that
 * level or one around it, where it follows them already. Any other feature, and one whose bodies are not found, is made
 * where it was asked for.
 */
fun Part.levelFor(definition: FeatureDefinition, asked: ElementId?, evaluation: Evaluation): ElementId? {
    if (asked == null || definition.operation != null) return asked
    val faces = (definition.facesRead + definition.facesMoved).map { baseOf(FaceName(it.value)) }.toSet()
    val bodies = definition.bodiesRead.toSet() +
        evaluation.bodies.filterValues { body -> body.faces.any { baseOf(it.name) in faces } }.keys
    val levels = features.filter { feature -> evaluation.featureBodies[feature.id]?.keys?.any(bodies::contains) == true }
        .map { it.element }
    if (levels.isEmpty()) return asked
    val outermost = levels.minByOrNull { level -> level?.let { ancestors(it).size + 1 } ?: 0 }
    return if (outermost == asked || (outermost != null && asked in ancestors(outermost))) asked else outermost
}
