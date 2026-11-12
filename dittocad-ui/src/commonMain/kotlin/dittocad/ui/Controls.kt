package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.Dropdown
import com.isycat.compose.components.DropdownOption
import dittocad.code.Control
import dittocad.code.ControlId
import dittocad.code.ControlOrigin
import dittocad.code.ControlType
import dittocad.code.ControlValue
import dittocad.code.ParameterRole
import dittocad.code.units.Dimension
import dittocad.model.document.CodeFeature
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
    val source = (part.feature(feature).definition as CodeFeature).source
    scripts.withControl(source, control, value).valueOrNull()?.let { written ->
        // The source alone changes: what the volume makes, and with what, stays as it was.
        update(feature) { it.copy(definition = (it.definition as CodeFeature).copy(source = written)) }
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
        control.type == ControlType.Whole && value.number.text.any { it == '.' || it == 'e' || it == 'E' } ->
            FieldCheck.Invalid("a whole number is wanted")
        else -> FieldCheck.Valid(null, definition)
    }
}

/**
 * One control, as what it holds is set: a measure or a number in the number field, a measure in its unit and a whole
 * number without a fraction; a truth as a switch; an enum's entry as a choice among its entries, a row of them where
 * they are few, else a list. [set] takes the value chosen.
 */
@Composable
fun ControlRow(control: Control, set: (ControlValue) -> Unit) {
    when (val type = control.type) {
        ControlType.Truth -> Row(
            Modifier.fillMaxWidth().padding(vertical = 3.dp).testTag("$CONTROL_ROW:${control.id.value}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(control.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(checked = control.value == TRUE, onCheckedChange = { set(if (it) TRUE else FALSE) })
        }
        is ControlType.Choice -> {
            val chosen = (control.value as? ControlValue.Entry)?.name
            if (type.entries.size <= CHOICES_IN_A_ROW) {
                Box(Modifier.testTag("$CONTROL_ROW:${control.id.value}")) {
                    Choice(control.label, type.entries, chosen ?: type.entries.first(), ::entryName) { set(ControlValue.Entry(it)) }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(control.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
                    Dropdown(
                        type.entries.map { DropdownOption(it, entryName(it)) },
                        chosen,
                        { set(ControlValue.Entry(it)) },
                        Modifier.weight(1f).testTag("$CONTROL_ROW:${control.id.value}"),
                    )
                }
            }
        }
        else -> NumberField(control.label, control.value.toString(), controlCheck(control), { written ->
            ControlValue.parse(written)?.let(set)
        })
    }
}

/** An enum's entry as it reads: `CHAMFER` as Chamfer, `HALF_ROUND` as Half round. */
fun entryName(entry: String): String = entry.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)

/** Marks a control that is no number field, by its id. */
const val CONTROL_ROW = "control-row"

private val TRUE = ControlValue.Entry("true")
private val FALSE = ControlValue.Entry("false")

// An enum of this many entries or fewer is chosen from one row of them; more, from a list.
private const val CHOICES_IN_A_ROW = 4
