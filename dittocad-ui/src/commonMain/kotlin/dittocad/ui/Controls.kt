package dittocad.ui

import dittocad.code.Control
import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId

/** The controls [feature]'s script offers: its literals, each a value the window can set; none for a visual feature. */
fun Session.controls(feature: FeatureId): List<Control> = evaluation.scripts[feature]?.controls.orEmpty()

/** Sets a literal of [feature]'s script through its [control], written as typed; the rest of the source stays as written. */
fun Session.setControl(feature: FeatureId, control: ControlId, value: ControlValue) {
    val source = (document.feature(feature).definition as FeatureDefinition.Code).source
    scripts.withControl(source, control, value).valueOrNull()?.let { written ->
        // The source alone changes: what the volume makes, and with what, stays as it was.
        update(feature) { it.copy(definition = (it.definition as FeatureDefinition.Code).copy(source = written)) }
    }
}

/**
 * Checks what is typed into [control]: a number with a unit of the same kind as the literal's, or none where it has
 * none; a bare number is taken in the field's unit, as every number field takes it.
 */
fun controlCheck(control: Control): (String) -> FieldCheck = { text ->
    val definition = definitionOf(text, control.value.dimension)
    val value = ControlValue.parse(definition)
    when {
        value == null -> FieldCheck.Invalid("a number as the script writes it, with its unit: ${control.value}")
        value.dimension != control.value.dimension -> FieldCheck.Invalid("this is ${value.dimension}; ${control.value.dimension} is wanted")
        else -> FieldCheck.Valid(null, definition)
    }
}
