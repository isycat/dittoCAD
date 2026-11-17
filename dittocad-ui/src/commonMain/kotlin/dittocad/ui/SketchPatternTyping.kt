package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.evaluateExpression
import kotlin.math.PI

/**
 * The pattern whose count and step typing sets in the open sketch: the one just made, or the one picked alone; null for
 * none.
 */
fun Session.patternTyped(): Int? {
    val mode = view.sketch
    val sketch = mode.feature?.let { (part.featureOrNull(it)?.definition as? SketchFeature)?.sketch } ?: return null
    val index = mode.patterning ?: (mode.picked.singleOrNull() as? SketchItem.Constraint)?.index ?: return null
    return index.takeIf { sketch.constraints.getOrNull(it)?.let(::patternCount) != null }
}

/**
 * Sets the pattern [patternTyped] names in sketch [feature] to [typed]: how many in all, two or more, and after a comma
 * its step, a linear pattern's spacing or a circular one's angle. A circular pattern given its count alone goes once
 * round. False, typing on, where what is typed is not that.
 */
fun Session.placePattern(feature: FeatureId, typed: String): Boolean {
    val index = patternTyped()
    val solved = evaluation.sketches[feature]
    val sketch = (part.featureOrNull(feature)?.definition as? SketchFeature)?.sketch
    val circular = index?.let { sketch?.constraints?.getOrNull(it) } is SketchConstraint.CircularPattern
    val asked = typedPattern(typed, circular)
    if (index == null || solved == null || asked == null) return false
    view.sketch.typed = null
    view.sketch.patterning = null
    editSketch(feature) { it.repatterned(index, solved, asked.first, asked.second) }
    return true
}

/** The count [typed] gives a pattern, [circular] or not, and its step as written and as a number, where it gives one. */
private fun Session.typedPattern(typed: String, circular: Boolean): Pair<Int, Pair<String, Double>?>? {
    val parts = typed.split(',').map { it.trim() }
    val count = parts.first().toIntOrNull()?.takeIf { it >= 2 && parts.size <= 2 } ?: return null
    val written = parts.getOrNull(1) ?: return count to (if (circular) (2 * PI / count).let { startingAngle(it) to it } else null)
    val dimension = if (circular) Dimension.ANGLE else Dimension.LENGTH
    val definition = definitionOf(written, dimension, evaluation.parameters.inScope)
    return evaluateExpression(definition, evaluation.parameters.inScope).valueOrNull()
        ?.takeIf { it.dimension == dimension && it.value > 0.0 }?.let { count to (definition to it.value) }
}
