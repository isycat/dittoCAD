package dittocad.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.Parameter

/**
 * The part's parameters as one table on the inspector's grid: each a name and its expression, edited where it is and
 * showing what it comes to, removed from the button that shows in its field under the pointer. [ADD_PARAMETER] opens a
 * row like the others under them, a name and a value, with the name ready for typing; it goes again once added, on
 * Escape, or when left with nothing in it. A bare number in the value is taken in the unit its chip shows, millimetres
 * unless the chip is clicked to degrees or a plain number.
 */
@Composable
fun ParametersSection(session: Session) {
    val values = session.evaluation.parameters.inScope
    var adding by remember { mutableStateOf(false) }
    val naming = remember { FocusRequester() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Heading("Parameters", Modifier.weight(1f))
        Box(Modifier.testTag(ADD_PARAMETER)) {
            PanelButton(Icons.Outlined.Add, "Add parameter") {
                if (adding) naming.requestFocus() else adding = true
            }
        }
    }
    session.document.parameters.forEach { ParameterRow(session, it, values) }
    if (adding) NewParameterRow(session, values, naming) { adding = false }
}

@Composable
private fun ParameterRow(session: Session, parameter: Parameter, values: Map<String, Quantity>) {
    val pointer = remember { MutableInteractionSource() }
    val pointed by pointer.collectIsHoveredAsState()
    val focus = remember { FocusRequester() }
    // Asked for by a name in a value: its field takes the keyboard, which brings it into view.
    LaunchedEffect(session.view.goingTo) {
        if (session.view.goingTo == parameter.name) {
            focus.requestFocus()
            session.view.goingTo = null
        }
    }
    Box(Modifier.hoverable(pointer).testTag("$PARAMETER_ROW:${parameter.name}")) {
        NumberField(
            parameter.name,
            parameter.expression,
            // A bare number keeps the parameter what it is: a length stays a length.
            expressionCheck(values - parameter.name, values[parameter.name]?.dimension?.takeIf { it != Dimension.NONE }),
            { session.setParameter(parameter.name, it) },
            Modifier.focusRequester(focus),
            action = {
                if (pointed) InFieldButton(Icons.Outlined.Close, "Remove ${parameter.name}") { session.removeParameter(parameter.name) }
            },
        )
    }
}

/** How a bare number in a new parameter is taken: the chip beside it says, and a click moves it on to the next. */
private enum class NewUnit(val dimension: Dimension?) {
    LENGTH(Dimension.LENGTH),
    ANGLE(Dimension.ANGLE),
    NUMBER(null),
    ;

    /** What the chip says: the unit a bare number is taken in, or 1 for a plain number. */
    val chip: String get() = Units.takenFor(dimension)?.symbol ?: "1"
}

/**
 * A new parameter's row, laid out as the others: its name where theirs are, which takes only what a name may hold, and
 * its value. Enter in the name goes on to the value; Enter in the value adds it; Escape, or leaving the row with nothing
 * in it, [closes] it; leaving it filled in adds it where it can be added.
 */
@Composable
private fun NewParameterRow(session: Session, values: Map<String, Quantity>, naming: FocusRequester, closes: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var unit by remember { mutableIntStateOf(0) }
    val valuing = remember { FocusRequester() }
    LaunchedEffect(Unit) { naming.requestFocus() }
    val kind = NewUnit.entries[unit]
    val check = value.takeIf { it.isNotBlank() }?.let { expressionCheck(values, kind.dimension)(it) }
    val problem = when {
        session.document.parameters.any { it.name == name } -> "$name is already a parameter"
        else -> (check as? FieldCheck.Invalid)?.reason
    }
    fun add() {
        val valid = check as? FieldCheck.Valid ?: return
        if (name.isEmpty() || problem != null) return
        session.setParameter(name, valid.definition)
        closes()
    }
    fun keys(enter: () -> Unit) = Modifier.onPreviewKeyEvent { event ->
        val down = event.type == KeyEventType.KeyDown
        when {
            down && event.key == Key.Enter -> true.also { enter() }
            down && event.key == Key.Escape -> true.also { closes() }
            else -> false
        }
    }
    var held by remember { mutableStateOf(false) }
    val leaving = Modifier.onFocusChanged { state ->
        if (held && !state.hasFocus) if (name.isEmpty() && value.isBlank()) closes() else add()
        held = state.hasFocus
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).then(leaving)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(
                name,
                { typed -> name = nameFrom(typed) },
                Modifier.width(LABEL_WIDTH).padding(end = 8.dp).focusRequester(naming).testTag(NEW_PARAMETER_NAME)
                    .then(keys { valuing.requestFocus() }),
                invalid = session.document.parameters.any { it.name == name },
                placeholder = "Name",
            )
            Field(
                value,
                { value = it },
                Modifier.weight(1f).focusRequester(valuing).testTag(NEW_PARAMETER_VALUE).then(keys(::add)),
                invalid = check is FieldCheck.Invalid,
                placeholder = "Value",
                trailing = (check as? FieldCheck.Valid)?.shown?.let { "= $it" },
                end = { UnitChip(kind) { unit = (unit + 1) % NewUnit.entries.size } },
            )
        }
        problem?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = LABEL_WIDTH, top = 2.dp),
            )
        }
    }
}

/** What may be kept of [typed] as a name: letters, digits and underscores, a space taken as one, a letter first. */
private fun nameFrom(typed: String): String =
    typed.map { if (it == ' ') '_' else it }.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }
        .dropWhile { it !in 'a'..'z' && it !in 'A'..'Z' }.joinToString("")

/** A button small enough to sit inside a field without making it taller. */
@Composable
private fun InFieldButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    HoverTooltip(tooltip = { Tip(description) }) {
        Box(
            Modifier.padding(start = 4.dp).size(IN_FIELD).clip(CircleShape).clickable(onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(IN_FIELD_ICON), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun UnitChip(unit: NewUnit, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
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

/** Marks each parameter's row, by its name; the button that adds one; a new one's name and value; and its unit's chip. */
const val PARAMETER_ROW = "parameter-row"
const val ADD_PARAMETER = "add-parameter"
const val NEW_PARAMETER_NAME = "new-parameter-name"
const val NEW_PARAMETER_VALUE = "new-parameter-value"
const val UNIT_CHIP = "unit-chip"

private val CHIP_HEIGHT = 22.dp
private val IN_FIELD = 20.dp
private val IN_FIELD_ICON = 14.dp
