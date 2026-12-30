package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.evaluateExpression
import kotlin.math.PI

/**
 * The pattern whose count and step typing sets in the open sketch: the one just made, or the one picked alone until its
 * size is closed; null for none.
 */
fun Session.patternTyped(): Int? {
    val mode = view.sketch
    val sketch = mode.feature?.let { (part.featureOrNull(it)?.definition as? SketchFeature)?.sketch } ?: return null
    val index =
        mode.patterning ?: (mode.picked.singleOrNull() as? SketchItem.Constraint)?.takeIf { it != mode.closed }?.index ?: return null
    return index.takeIf { sketch.constraints.getOrNull(it)?.let(::patternCount) != null }
}

/**
 * The sketch with the pattern [made] at [typed]: how many in all, two or more, and after a comma its step, a linear
 * pattern's spacing or a circular one's angle, either left as it is where it is not typed. A circular pattern given its
 * count alone goes once round. Null where what is typed is not that.
 */
internal fun Session.patternChange(made: MadeSize, typed: String): ((SketchDefinition) -> SketchDefinition)? {
    val pattern = made.from.constraints[made.index]
    val asked = typedPattern(typed, pattern is SketchConstraint.CircularPattern, patternCount(pattern)) ?: return null
    return { it.repatterned(made.index, made.solved, asked.first, asked.second) }
}

/** The count [typed] gives a pattern, [circular] or not, else [count], and its step as written and as a number, where it gives one. */
private fun Session.typedPattern(typed: String, circular: Boolean, count: Int?): Pair<Int, Pair<String, Double>?>? {
    val parts = typed.split(',').map { it.trim() }
    val written = parts.getOrNull(1).orEmpty()
    val asked = (if (parts.first().isEmpty() && written.isNotEmpty()) count else parts.first().toIntOrNull())
        ?.takeIf { it >= 2 && parts.size <= 2 } ?: return null
    if (written.isEmpty()) return asked to (if (circular) (2 * PI / asked).let { startingAngle(it) to it } else null)
    val dimension = if (circular) Dimension.ANGLE else Dimension.LENGTH
    val definition = definitionOf(written, dimension, evaluation.parameters.inScope)
    return evaluateExpression(definition, evaluation.parameters.inScope).valueOrNull()
        ?.takeIf { it.dimension == dimension && it.value > 0.0 }?.let { asked to (definition to it.value) }
}
