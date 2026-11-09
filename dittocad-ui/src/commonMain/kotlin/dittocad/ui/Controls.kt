package dittocad.ui

import dittocad.code.Control
import dittocad.code.ControlId
import dittocad.code.ControlOrigin
import dittocad.code.ControlType
import dittocad.code.ControlValue
import dittocad.code.ParameterRole
import dittocad.code.units.Dimension
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId

/**
 * The controls [feature]'s script offers: its parameters' values, and its top-level vals' where [Session.offerValues]
 * says so; never any other literal. None for a visual feature.
 */
fun Session.controls(feature: FeatureId): List<Control> = evaluation.scripts[feature]?.controls.orEmpty().filter {
    it.origin == ControlOrigin.PARAMETER || (offerValues && it.origin == ControlOrigin.VALUE)
}

/**
 * The handles of [feature]'s script parameters that are its x, y, z, width or height: each at the box of what the
 * parameter shapes, writing the parameter's value as it is dragged. A position may go to nothing or below; a size not.
 */
fun Session.scriptHandlesOf(feature: FeatureId): List<Handle> {
    val controls = evaluation.scripts[feature]?.controls.orEmpty()
    return evaluation.scriptHandles[feature].orEmpty().mapNotNull { handle ->
        val control = controls.firstOrNull { it.id == handle.control } ?: return@mapNotNull null
        val number = control.value as? ControlValue.Number ?: return@mapNotNull null
        val unit = number.unit?.takeIf { it.dimension == Dimension.LENGTH } ?: return@mapNotNull null
        val millimetres = number.number.toDouble() * unit.size * (if (number.negative) -1.0 else 1.0)
        val position = handle.role in POSITIONS
        Handle(
            handle.parameter,
            handle.point,
            handle.direction.normalized(),
            millimetres,
            Moves.Numbers(listOf(Term(Target.Control(control.id), millimetres, 1.0))),
            free = position,
        )
    }
}

// The roles that place rather than size: their values may be nothing or below.
private val POSITIONS = setOf(ParameterRole.X, ParameterRole.Y, ParameterRole.Z)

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
    val wanted = (control.type as? ControlType.Measure)?.dimension ?: Dimension.NONE
    val definition = definitionOf(text, wanted)
    val value = ControlValue.parse(definition)
    when {
        value == null -> FieldCheck.Invalid("a number as the script writes it, with its unit: ${control.value}")
        value.dimension != wanted -> FieldCheck.Invalid("this is ${value.dimension}; $wanted is wanted")
        else -> FieldCheck.Valid(null, definition)
    }
}
