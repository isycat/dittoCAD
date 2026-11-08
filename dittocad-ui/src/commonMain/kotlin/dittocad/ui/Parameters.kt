package dittocad.ui

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.Parameter

/**
 * The part's parameters as one table on the inspector's grid: each a name and its expression, edited where it is and
 * showing what it comes to, removed from the button that shows on its row under the pointer. A new one is typed as
 * `name = value` in the row under them, which [ADD_PARAMETER] focuses; a bare number in it is taken in the unit its
 * chip shows, millimetres unless the chip is clicked to degrees or a plain number.
 */
@Composable
fun ParametersSection(session: Session) {
    val values = session.evaluation.parameters.document
    val adding = remember { FocusRequester() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Heading("Parameters", Modifier.weight(1f))
        PanelButton(Icons.Outlined.Add, "Add parameter") { adding.requestFocus() }
    }
    session.document.parameters.forEach { ParameterRow(session, it, values) }
    NewParameterRow(session, values, adding)
}

@Composable
private fun ParameterRow(session: Session, parameter: Parameter, values: Map<String, Quantity>) {
    val pointer = remember { MutableInteractionSource() }
    val pointed by pointer.collectIsHoveredAsState()
    Box(Modifier.hoverable(pointer).testTag("$PARAMETER_ROW:${parameter.name}")) {
        NumberField(
            parameter.name,
            parameter.expression,
            // A bare number keeps the parameter what it is: a length stays a length.
            expressionCheck(values - parameter.name, values[parameter.name]?.dimension?.takeIf { it != Dimension.NONE }),
            { session.setParameter(parameter.name, it) },
            action = {
                if (pointed) {
                    PanelButton(Icons.Outlined.Close, "Remove ${parameter.name}") { session.removeParameter(parameter.name) }
                } else {
                    Box(Modifier.size(ROW_ACTION))
                }
            },
        )
    }
}

/** How a bare number in a new parameter is taken: the chip beside it says, and a click moves it on to the next. */
private enum class NewUnit(val chip: String, val dimension: Dimension?, val tip: String) {
    LENGTH("mm", Dimension.LENGTH, "A bare number is a length in millimetres"),
    ANGLE("deg", Dimension.ANGLE, "A bare number is an angle in degrees"),
    NUMBER("1", null, "A bare number is a plain number"),
}

@Composable
private fun NewParameterRow(session: Session, values: Map<String, Quantity>, focus: FocusRequester) {
    var text by remember { mutableStateOf("") }
    var unit by remember { mutableIntStateOf(0) }
    val kind = NewUnit.entries[unit]
    val typed = NEW_PARAMETER.matchEntire(text.trim())
    val name = typed?.groupValues?.get(1).orEmpty()
    val check = typed?.let { expressionCheck(values, kind.dimension)(it.groupValues[2]) }
    val problem = when {
        text.isBlank() -> null
        typed == null -> "write a name, then = and its value, as width = 40"
        session.document.parameters.any { it.name == name } -> "$name is already a parameter"
        else -> (check as? FieldCheck.Invalid)?.reason
    }
    fun add() {
        val valid = check as? FieldCheck.Valid ?: return
        if (problem != null) return
        session.setParameter(name, valid.definition)
        text = ""
    }
    val keys = Modifier.onPreviewKeyEvent { event ->
        val down = event.type == KeyEventType.KeyDown
        when {
            down && event.key == Key.Enter -> true.also { add() }
            down && event.key == Key.Escape && text.isNotEmpty() -> true.also { text = "" }
            else -> false
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(
                text,
                { text = it },
                Modifier.weight(1f).focusRequester(focus).testTag(ADD_PARAMETER).then(keys),
                invalid = problem != null,
                placeholder = "name = value",
                trailing = (check as? FieldCheck.Valid)?.shown?.takeIf { problem == null }?.let { "= $it" },
                end = { UnitChip(kind) { unit = (unit + 1) % NewUnit.entries.size } },
            )
            Box(Modifier.size(ROW_ACTION))
        }
        problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun UnitChip(unit: NewUnit, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    HoverTooltip(tooltip = { Tip("${unit.tip}; click to change") }) {
        Surface(
            onClick = onClick,
            shape = MaterialTheme.shapes.small,
            color = colors.surfaceContainerHighest,
            modifier = Modifier.padding(start = 6.dp).height(CHIP_HEIGHT).testTag(UNIT_CHIP),
        ) {
            Box(Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                Text(unit.chip, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

/** Marks each parameter's row, by its name; the row a new parameter is typed in; and the chip for its unit. */
const val PARAMETER_ROW = "parameter-row"
const val ADD_PARAMETER = "add-parameter"
const val UNIT_CHIP = "unit-chip"

// A name, an equals sign and what follows it.
private val NEW_PARAMETER = Regex("""([A-Za-z][A-Za-z0-9_]*)\s*=\s*(.+)""")

// The room each row keeps at its end for its button, so every field ends on one line.
private val ROW_ACTION = 28.dp
private val CHIP_HEIGHT = 22.dp
