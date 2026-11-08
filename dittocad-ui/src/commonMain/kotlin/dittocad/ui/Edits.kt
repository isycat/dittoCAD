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
        ExtrudeOperation.NewBody -> made
    }
    current.copy(definition = extrude.copy(operation = operation))
}
