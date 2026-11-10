package dittocad.ui

import dittocad.code.ControlValue
import dittocad.code.units.Dimension
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.withOperation
import dittocad.model.evaluation.evaluateExpression
import dittocad.viewport.EdgeKey

/** Keeps [body] out of [feature]'s targets whatever the geometry, or lets the geometry decide again. */
fun Session.toggleExclude(feature: FeatureId, body: BodyId) = update(feature) { current ->
    val operation = current.definition.operation ?: return@update current
    val scope = operation.targets ?: return@update current
    val toggled = scope.copy(exclude = if (body in scope.exclude) scope.exclude - body else scope.exclude + body)
    current.copy(definition = current.definition.withOperation(operation.withTargets(toggled)))
}

/** Sets, as one change, what one step of a drag on [feature]'s handle sets: its numbers, or the parameters that give them. */
fun Session.dragTo(feature: FeatureId, changes: List<Change>) = change(
    changes.fold(part) { next, step ->
        when (val target = step.number) {
            is Target.Parameter -> next.withParameter(target.name, step.expression)
            is Target.Control -> next.updating(feature) { current ->
                val code = current.definition as FeatureDefinition.Code
                val written = ControlValue.parse(step.expression)?.let { scripts.withControl(code.source, target.id, it).valueOrNull() }
                current.copy(definition = code.copy(source = written ?: code.source))
            }
            is Target.Of -> next.updating(target.feature) { current ->
                current.copy(definition = current.definition.withNumber(target.inner, step.expression))
            }
            else -> next.updating(feature) { current -> current.copy(definition = current.definition.withNumber(target, step.expression)) }
        }
    },
)

/**
 * [this] definition with [target], an extrusion's size, a blend's or the coordinate of an origin, written as
 * [expression]; a definition without that number stays as it is.
 */
internal fun FeatureDefinition.withNumber(target: Target, expression: String): FeatureDefinition {
    fun List<String>.with(axis: Int) = mapIndexed { index, written -> if (index == axis) expression else written }
    return when (target) {
        is Target.Size -> when (this) {
            is FeatureDefinition.Extrude -> withSize(target.field, expression)
            // A blend has one size, a fillet's radius or a chamfer's distance, whichever its size is drawn as.
            is FeatureDefinition.Blend -> copy(size = expression)
            else -> this
        }
        is Target.Origin -> when (this) {
            is FeatureDefinition.Extrude -> copy(origin = origin.with(target.axis))
            is FeatureDefinition.Sketch -> copy(sketch = sketch.copy(origin = sketch.origin.with(target.axis)))
            is FeatureDefinition.Construction -> copy(
                datum = when (val datum = datum) {
                    is Datum.Plane -> datum.copy(origin = datum.origin.with(target.axis))
                    is Datum.Line -> datum.copy(origin = datum.origin.with(target.axis))
                    is Datum.Point -> datum.copy(origin = datum.origin.with(target.axis))
                    is Datum.ThroughPoints -> datum.copy(points = listOf(datum.origin.with(target.axis)) + datum.points.drop(1))
                },
            )
            is FeatureDefinition.Code, is FeatureDefinition.PressPull, is FeatureDefinition.Blend, is FeatureDefinition.Revolve,
            is FeatureDefinition.Pattern, is FeatureDefinition.Mirror, is FeatureDefinition.PlaneCut, is FeatureDefinition.Shell,
            is FeatureDefinition.Draft,
            -> this
        }
        is Target.Point -> when (this) {
            is FeatureDefinition.Construction -> (datum as? Datum.ThroughPoints)?.let { through ->
                copy(
                    datum = through.copy(
                        points = through.points.mapIndexed { index, point ->
                            if (index ==
                                target.point
                            ) {
                                point.with(target.axis)
                            } else {
                                point
                            }
                        },
                    ),
                )
            } ?: this
            else -> this
        }
        is Target.SketchSize, is Target.SketchPoint, is Target.SketchRadius -> (this as? FeatureDefinition.Sketch)?.let { sketch ->
            copy(sketch = sketch.sketch.withNumber(target, expression))
        } ?: this
        is Target.Parameter, is Target.Control, is Target.Of -> this
    }
}

/** [this] sketch with its size, point coordinate or free radius [target] written as [expression], a coordinate or radius in millimetres. */
private fun SketchDefinition.withNumber(target: Target, expression: String): SketchDefinition {
    val millimetres by lazy { evaluateExpression(expression, emptyMap()).valueOrNull()?.takeIf { it.dimension == Dimension.LENGTH }?.value }
    return when (target) {
        is Target.SketchSize -> copy(
            constraints = constraints.mapIndexed { index, c ->
                if (index ==
                    target.index
                ) {
                    resized(c, expression)
                } else {
                    c
                }
            },
        )
        is Target.SketchPoint -> millimetres?.let { at ->
            copy(
                points = points.map {
                    if (it.id != target.point) {
                        it
                    } else if (target.axis == 0) {
                        it.copy(x = at)
                    } else {
                        it.copy(y = at)
                    }
                },
            )
        } ?: this
        is Target.SketchRadius -> millimetres?.let { radius ->
            copy(
                curves = curves.map { curve ->
                    when {
                        curve.id != target.curve -> curve
                        curve is SketchCurve.Circle -> curve.copy(radius = radius)
                        curve is SketchCurve.Arc -> curve.copy(radius = radius)
                        else -> curve
                    }
                },
            )
        } ?: this
        else -> this
    }
}

/**
 * Adds a blend of [shape] on [edges], each named by the two faces it lies between, and selects it for its size to be
 * set; an edge that does not lie between two faces is left out.
 */
fun Session.blend(edges: List<EdgeKey>, shape: BlendShape) {
    val named = edges.mapNotNull { key ->
        key.faces.map {
            FaceReference(it.value)
        }.sortedBy { it.value }.takeIf { it.size == 2 }?.let { (first, second) -> EdgeReference(first, second) }
    }.distinct()
    if (named.isEmpty()) return
    add(shape.word.replaceFirstChar(Char::uppercase), FeatureDefinition.Blend(named, BLEND_SIZE, shape))
}

/** The size a new blend starts at: a radius, or a distance along each face. */
private const val BLEND_SIZE = "2 mm"

/** Removes [feature] from the part; its bodies go with it, and the selection lets go of what is gone. */
fun Session.delete(feature: FeatureId) = change(part.copy(features = part.features.filterNot { it.id == feature }))

/** Adds a feature named after [base], numbered past those already named so, to the element being edited, and selects it. */
fun Session.add(base: String, definition: FeatureDefinition) {
    val (next, id) = part.adding(freeName(base, part.features.map { it.name }), definition, element = view.editing)
    change(next)
    view.select(Selection.Feature(id))
}

/** Goes to parameter [name], the part's or the document's, showing them with its row ready to edit; false where there is none. */
fun Session.goToParameter(name: String): Boolean {
    if (part.parameters.none { it.name == name } && document.parameters.none { it.name == name }) return false
    view.select(Selection.Empty)
    view.goingTo = name
    return true
}

/** Changes [feature] of the part being edited as [change] says: its name, definition, priority or whether it is suppressed. */
fun Session.update(feature: FeatureId, change: (Feature) -> Feature) = change(part.updating(feature, change))
