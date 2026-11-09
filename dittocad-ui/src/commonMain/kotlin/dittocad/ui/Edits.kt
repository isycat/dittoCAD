package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.TargetScope

fun Session.removeParameter(name: String) = change(document.copy(parameters = document.parameters.filterNot { it.name == name }))

/** Keeps [body] out of [feature]'s targets whatever the geometry, or lets the geometry decide again. */
fun Session.toggleExclude(feature: FeatureId, body: BodyId) = update(feature) { current ->
    val extrude = current.definition as FeatureDefinition.Extrude
    fun TargetScope.toggled() = copy(exclude = if (body in exclude) exclude - body else exclude + body)
    val operation = when (val made = extrude.operation) {
        is ExtrudeOperation.Cut -> ExtrudeOperation.Cut(made.targets.toggled())
        is ExtrudeOperation.Join -> ExtrudeOperation.Join(made.targets.toggled())
        is ExtrudeOperation.Intersect -> ExtrudeOperation.Intersect(made.targets.toggled())
        ExtrudeOperation.NewBody -> made
    }
    current.copy(definition = extrude.copy(operation = operation))
}

/** Sets, as one change, what one step of a drag on [feature]'s handle sets: its numbers, or the parameters that give them. */
fun Session.dragTo(feature: FeatureId, changes: List<Change>) = change(
    changes.fold(document) { next, step ->
        when (val target = step.number) {
            is Target.Parameter -> next.withParameter(target.name, step.expression)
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
    is Target.Parameter -> this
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
