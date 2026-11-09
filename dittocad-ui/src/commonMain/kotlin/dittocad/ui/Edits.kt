package dittocad.ui

import dittocad.code.ControlValue
import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.withOperation

fun Session.removeParameter(name: String) = change(document.copy(parameters = document.parameters.filterNot { it.name == name }))

/** Keeps [body] out of [feature]'s targets whatever the geometry, or lets the geometry decide again. */
fun Session.toggleExclude(feature: FeatureId, body: BodyId) = update(feature) { current ->
    val operation = current.definition.operation ?: return@update current
    val scope = operation.targets ?: return@update current
    val toggled = scope.copy(exclude = if (body in scope.exclude) scope.exclude - body else scope.exclude + body)
    current.copy(definition = current.definition.withOperation(operation.withTargets(toggled)))
}

/** Sets, as one change, what one step of a drag on [feature]'s handle sets: its numbers, or the parameters that give them. */
fun Session.dragTo(feature: FeatureId, changes: List<Change>) = change(
    changes.fold(document) { next, step ->
        when (val target = step.number) {
            is Target.Parameter -> next.withParameter(target.name, step.expression)
            is Target.Control -> next.updating(feature) { current ->
                val code = current.definition as FeatureDefinition.Code
                val written = ControlValue.parse(step.expression)?.let { scripts.withControl(code.source, target.id, it).valueOrNull() }
                current.copy(definition = code.copy(source = written ?: code.source))
            }
            else -> next.updating(feature) { current ->
                current.copy(definition = (current.definition as FeatureDefinition.Extrude).withNumber(target, step.expression))
            }
        }
    },
)

/** [this] extrusion with [target], a size or a coordinate of its origin, written as [expression]. */
private fun FeatureDefinition.Extrude.withNumber(target: Target, expression: String): FeatureDefinition.Extrude = when (target) {
    is Target.Size -> withSize(target.field, expression)
    is Target.Origin -> copy(origin = origin.mapIndexed { axis, written -> if (axis == target.axis) expression else written })
    is Target.Parameter, is Target.Control -> this
}

fun Session.setParameter(name: String, expression: String) = change(document.withParameter(name, expression))

/** Removes [feature] from the part; its bodies go with it, and the selection lets go of what is gone. */
fun Session.delete(feature: FeatureId) = change(document.copy(features = document.features.filterNot { it.id == feature }))

/** Adds a feature named after [base], numbered past those already named so, to the element being edited, and selects it. */
fun Session.add(base: String, definition: FeatureDefinition) {
    val (next, id) = document.adding(freeName(base, document.features.map { it.name }), definition, element = view.editing)
    change(next)
    view.select(Selection.Feature(id))
}

/** Goes to parameter [name], showing the part's parameters with its row ready to edit; false where there is none. */
fun Session.goToParameter(name: String): Boolean {
    if (document.parameters.none { it.name == name }) return false
    view.select(Selection.Empty)
    view.goingTo = name
    return true
}
