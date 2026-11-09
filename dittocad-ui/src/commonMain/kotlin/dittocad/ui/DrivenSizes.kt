package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.evaluation.frameOn
import dittocad.numbers.Notation
import dittocad.viewport.Annotation

/** The numbers of an extrusion's definition that are sizes on the model. */
enum class SizeField(val label: String) { WIDTH("Width"), HEIGHT("Height"), RADIUS("Radius"), DISTANCE("Distance") }

/**
 * A size a definition drives: which number it is, by its [label], its expression as written, and where it is drawn.
 * A [measured] one is what the geometry measures where nothing drives it yet; set, it becomes a dimension.
 */
class DrivenSize(val label: String, val expression: String, val annotation: Annotation, val measured: Boolean = false)

/**
 * The sizes [feature]'s definition drives, at the geometry they size, with [parameters]' values: an extrusion's
 * width and height beside its profile's edges, or its radius from the profile's centre, on the end of the sweep that
 * faces a viewer looking from [facing], and how far it sweeps along an edge of the sweep. None where a number does not
 * evaluate to a length: the feature's failure says why.
 */
fun drivenSizes(feature: Feature, parameters: Map<String, Quantity>, facing: Vec3): List<DrivenSize> {
    val extrude = feature.definition as? FeatureDefinition.Extrude ?: return emptyList()
    val profile = when (val shape = extrude.profile) {
        is ProfileDefinition.Rectangle -> listOf(shape.width, shape.height)
        is ProfileDefinition.Circle -> listOf(shape.radius)
        // A sketch's sizes are its own, edited in the sketch.
        is ProfileDefinition.Sketched -> return emptyList()
    }
    val lengths = (extrude.origin + extrude.distance + profile).associateWith { expression ->
        evaluateExpression(expression, parameters).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value
    }
    val known = lengths.mapNotNull { (expression, value) -> value?.let { expression to it } }.toMap()
    return if (known.size < lengths.size) emptyList() else placed(extrude, known::getValue, facing) { labelOf(it, parameters) }
}

/** An extrusion's driven sizes, each number's value given by [length] and each label by [label]. */
private fun placed(
    extrude: FeatureDefinition.Extrude,
    length: (String) -> Double,
    facing: Vec3,
    label: (String) -> String,
): List<DrivenSize> {
    val start = extrude.origin.map(length).let { (x, y, z) -> Vec3(x, y, z) }
    val frame = frameOn(extrude.plane, start)
    val sweep = frame.z * length(extrude.distance)
    // The end of the sweep whose face looks towards the viewer: the far end faces along the sweep.
    val origin = if ((sweep dot facing) > 0) start + sweep else start
    fun size(field: SizeField, expression: String, annotation: (String) -> Annotation) =
        DrivenSize(field.label, expression, annotation(label(expression)))
    val (profile, edge) = when (val shape = extrude.profile) {
        is ProfileDefinition.Rectangle -> {
            val corner = origin + frame.x * length(shape.width)
            listOf(
                size(SizeField.WIDTH, shape.width) { Annotation.Span(origin, corner, -frame.y, it) },
                size(SizeField.HEIGHT, shape.height) { Annotation.Span(origin, origin + frame.y * length(shape.height), -frame.x, it) },
            ) to corner
        }
        is ProfileDefinition.Circle -> {
            val rim = origin + frame.x * length(shape.radius)
            listOf(size(SizeField.RADIUS, shape.radius) { Annotation.Radius(origin, rim, it) }) to rim
        }
        is ProfileDefinition.Sketched -> error("a sketched profile's sizes are the sketch's")
    }
    val from = if (origin == start) edge else edge - sweep
    val distance = size(SizeField.DISTANCE, extrude.distance) { Annotation.Span(from, from + sweep, frame.x, it) }
    return profile + distance
}

/** How a driven size reads: its value, after the expression that gives it where that is more than the value. */
private fun labelOf(expression: String, parameters: Map<String, Quantity>): String =
    evaluateExpression(expression, parameters).valueOrNull()?.let { sizeLabel(expression, it) } ?: expression

/**
 * How a size reads on the model: its [value], after the [expression] that gives it where that is more than the
 * number itself, as a parameter's name or a formula is.
 */
internal fun sizeLabel(expression: String, value: Quantity): String {
    val typed = expression.trim()
    val shown = value.written(Notation.ON_MODEL)
    return if (typed == shown || typed == value.written(Notation.DEFAULT)) shown else "$typed = $shown"
}

/** [definition] with the number [field] stands for written as [expression]. */
fun FeatureDefinition.Extrude.withSize(field: SizeField, expression: String): FeatureDefinition.Extrude = when (field) {
    SizeField.DISTANCE -> copy(distance = expression)
    SizeField.WIDTH -> copy(profile = (profile as ProfileDefinition.Rectangle).copy(width = expression))
    SizeField.HEIGHT -> copy(profile = (profile as ProfileDefinition.Rectangle).copy(height = expression))
    SizeField.RADIUS -> copy(profile = (profile as ProfileDefinition.Circle).copy(radius = expression))
}
