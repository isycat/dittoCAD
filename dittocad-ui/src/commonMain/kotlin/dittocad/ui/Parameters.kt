package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.ContextMenu
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Field
import com.isycat.compose.ditto.FieldButton
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.InlineEdit
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.Refusal
import dittocad.code.ExactQuantity
import dittocad.code.Expression
import dittocad.code.parseMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.Parameter

/**
 * The parameters of [scope] as one table on the inspector's grid: each a name and its expression, edited where it is
 * and showing what it comes to, removed from the button that shows in its field under the pointer. [ADD_PARAMETER]
 * opens a row like the others under them, a name and a value, with the name ready for typing; it goes again once added,
 * on Escape, or when left with nothing in it. A bare number in the value is taken in the unit its chip shows,
 * millimetres unless the chip is clicked to degrees or a plain number.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.ParametersSection(session: Session, scope: ParameterScope = ParameterScope.OfPart(session.active)) {
    val values = session.valuesFor(scope)
    val exact = session.exactFor(scope)
    var adding by remember(scope) { mutableStateOf(false) }
    val naming = remember { FocusRequester() }
    val ofDocument = scope == ParameterScope.OfDocument
    val title = if (ofDocument) Language.spoken.documentParameters() else Language.spoken.parameters()
    // A name asked for unfolds what holds it.
    val places = LocalPanelPlaces.current
    LaunchedEffect(session.view.goingTo) {
        if (session.parametersOf(scope).any { it.name == session.view.goingTo }) {
            places?.show(if (ofDocument) Panel.DOCUMENT_PARAMETERS else Panel.PARAMETERS)
        }
    }
    InspectorSection(if (ofDocument) Panel.DOCUMENT_PARAMETERS else Panel.PARAMETERS, title, actions = {
        Box(Modifier.testTag(if (ofDocument) ADD_DOCUMENT_PARAMETER else ADD_PARAMETER)) {
            IconButton(
                Icons.Outlined.Add,
                if (ofDocument) Language.spoken.addDocumentParameter() else Language.spoken.addParameter(),
                {
                    if (adding) naming.requestFocus() else adding = true
                },
            )
        }
    }) {
        val all = session.parametersOf(scope)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            all.forEachIndexed { at, parameter ->
                ParameterRow(session, scope, parameter, pieceShape(at == 0, at == all.lastIndex && !adding), values, exact)
            }
            if (adding) NewParameterRow(session, scope, pieceShape(all.isEmpty(), last = true), values, exact, naming) { adding = false }
        }
    }
}

/** A parameter's piece of the list: its name, its value with what is done to it at its end, its lock, and its range once open. */
@Composable
private fun ParameterRow(
    session: Session,
    scope: ParameterScope,
    parameter: Parameter,
    shape: Shape,
    values: Map<String, Quantity>,
    exact: Map<String, ExactQuantity>,
) {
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
    // Its least and most values, opened from its name as an accordion (owner, 2026-11-30).
    var ranged by remember(parameter.name) { mutableStateOf(false) }
    // A bare number keeps the parameter what it is: a length stays a length.
    val check = remember(values, exact, parameter.name) {
        val dimension = values[parameter.name]?.dimension?.takeIf { it != Dimension.NONE }
        expressionCheck(values - parameter.name, dimension, exact - parameter.name)
    }
    Column(Modifier.background(Ditto.raised, shape).hoverable(pointer).testTag("$PARAMETER_ROW:${parameter.name}")) {
        PieceLine {
            ParameterName(session, scope, parameter, Modifier.weight(NAME_SHARE)) { ranged = !ranged }
            val slides = parameterLimits(parameter, values)
            ValueField(
                parameter.name,
                parameter.expression,
                check,
                { session.setParameter(scope, parameter.name, it) },
                Modifier.weight(VALUE_SHARE).focusRequester(focus),
                limits = slides,
                step = slides?.let { detentStep(detentStep(it.max - it.min)) } ?: 1.0,
                trail = if (pointed) ({ ParameterActions(session, scope, parameter) }) else null,
            )
            ParameterLock(session, scope, parameter)
        }
        if (ranged) ParameterRange(session, scope, parameter, values, exact)
    }
}

/** What the pointer over a parameter offers in its field: Resolve where it is worked out, and Remove. */
@Composable
private fun ParameterActions(session: Session, scope: ParameterScope, parameter: Parameter) {
    if (!isNumber(parameter.expression)) {
        FieldButton(Icons.Outlined.Calculate, "Resolve ${parameter.name}") { session.resolveParameter(scope, parameter.name) }
    }
    FieldButton(DittoIcons.Close, "Remove ${parameter.name}") { session.removeParameter(scope, parameter.name) }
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
private fun NewParameterRow(
    session: Session,
    scope: ParameterScope,
    shape: Shape,
    values: Map<String, Quantity>,
    exact: Map<String, ExactQuantity>,
    naming: FocusRequester,
    closes: () -> Unit,
) {
    // The name is put right as its field is left, so the caret never jumps while it is typed.
    var typedName by remember { mutableStateOf("") }
    val name = nameFrom(typedName)
    var value by remember { mutableStateOf("") }
    var unit by remember { mutableIntStateOf(0) }
    val valuing = remember { FocusRequester() }
    LaunchedEffect(Unit) { naming.requestFocus() }
    val kind = NewUnit.entries[unit]
    val check = value.takeIf { it.isNotBlank() }?.let { expressionCheck(values, kind.dimension, exact)(it) }
    val taken = Language.spoken.isAlreadyAParameter(name).takeIf { session.parametersOf(scope).any { it.name == name } }

    // Whether it was added, the row then gone.
    fun add(): Boolean {
        val valid = check as? FieldCheck.Valid
        val adds = valid != null && name.isNotEmpty() && taken == null
        if (valid != null && adds) {
            session.setParameter(scope, name, valid.definition)
            closes()
        }
        return adds
    }

    val home = LocalHome.current

    // Until it is added, Enter leaves the keyboard in the row.
    fun keys(enter: () -> Unit) = Modifier.valueKeys(home, take = { enter() }, putBack = closes, refused = { true })
    var held by remember { mutableStateOf(false) }
    val leaving = Modifier.onFocusChanged { state ->
        if (held && !state.hasFocus) if (name.isEmpty() && value.isBlank()) closes() else add()
        held = state.hasFocus
    }
    Box(Modifier.background(Ditto.raised, shape).then(leaving)) {
        PieceLine {
            Field(
                typedName,
                { typedName = it },
                Language.spoken.name(),
                Modifier.weight(NAME_SHARE).focusRequester(naming).testTag(NEW_PARAMETER_NAME).typingField { it.hasFocus }
                    .onFocusChanged { if (!it.hasFocus) typedName = name }.then(keys { valuing.requestFocus() }),
                placeholder = Language.spoken.name(),
                error = taken,
                live = true,
            )
            Field(
                value,
                { value = it },
                Language.spoken.value(),
                Modifier.weight(VALUE_SHARE).focusRequester(valuing).testTag(NEW_PARAMETER_VALUE).typingField { it.hasFocus }
                    .then(keys { if (add()) home?.requestFocus() }),
                placeholder = Language.spoken.value(),
                error = (check as? FieldCheck.Invalid)?.reason,
                live = true,
                trail = {
                    (check as? FieldCheck.Valid)?.shown?.takeIf { !isNumber(value) }?.let { Caption("= $it") }
                    UnitChip(kind) { unit = (unit + 1) % NewUnit.entries.size }
                },
            )
        }
    }
}

/** What may be kept of [typed] as a name: letters, digits and underscores, a space taken as one, a letter first. */
private fun nameFrom(typed: String): String =
    typed.map { if (it == ' ') '_' else it }.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }
        .dropWhile { it !in 'a'..'z' && it !in 'A'..'Z' }.joinToString("")

/**
 * Whether [parameter] is locked, always shown in its field: a closed lock, where only editing it changes it, or an open
 * one, which dragging changes too. A click turns one into the other, one undo step.
 */
@Composable
private fun ParameterLock(session: Session, scope: ParameterScope, parameter: Parameter) {
    val drivable = parameter.drivable
    val description = if (drivable) unlockedTip(parameter.name) else lockedTip(parameter.name)
    IconButton(
        if (drivable) Icons.Outlined.LockOpen else DittoIcons.Lock,
        description,
        { session.setParameterDrivable(scope, parameter.name, !drivable) },
        Modifier.testTag("$PARAMETER_LOCK:${parameter.name}"),
        size = IconSize.Small,
    )
}

/** What a locked parameter's lock says. */
internal fun lockedTip(name: String): String = Language.spoken.lockedDraggingNeverChangesClickTo(name)

/** What a drivable parameter's open lock says. */
internal fun unlockedTip(name: String): String = Language.spoken.drivableDraggingChangesClickToLock(name)

/** Tags each parameter's lock, by the parameter's name after a colon. */
const val PARAMETER_LOCK = "parameter-lock"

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

/**
 * Marks each parameter's row, by its name; the buttons that add a part's and a document's; a new one's name and value;
 * and its unit's chip.
 */
const val PARAMETER_ROW = "parameter-row"
const val ADD_PARAMETER = "add-parameter"
const val ADD_DOCUMENT_PARAMETER = "add-document-parameter"
const val NEW_PARAMETER_NAME = "new-parameter-name"
const val NEW_PARAMETER_VALUE = "new-parameter-value"
const val UNIT_CHIP = "unit-chip"

private val CHIP_HEIGHT = 22.dp

// How a line's room is shared between the name and the value.
private const val NAME_SHARE = 0.4f
private const val VALUE_SHARE = 0.6f

/** Whether [expression] is a number as typed, with its unit and sign: nothing is left to resolve in it. */
private fun isNumber(expression: String): Boolean = parseMaths(expression).valueOrNull().let { read ->
    read is Expression.Literal || (read is Expression.Negation && read.operand is Expression.Literal)
}

/**
 * A parameter's name, with its own menu on the right button, as everything named has (regression case 278): Rename,
 * which edits the name where it stands, Resolve where its value is an expression, and Remove. A click on the name opens
 * or closes its range ([toggle]); a double click renames it as Rename does (report 348).
 */
@Composable
private fun ParameterName(session: Session, scope: ParameterScope, parameter: Parameter, modifier: Modifier, toggle: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    if (renaming) {
        val from = parameter.name
        return InlineEdit(
            from,
            { to -> if (to != from) session.renameParameter(scope, from, to) },
            { renaming = false },
            modifier.typingField { it.hasFocus }.testTag(PARAMETER_RENAME),
            height = FIELD_HEIGHT,
            check = { to -> if (to == from) null else session.parameterRenameProblem(scope, from, to)?.let(::Refusal) },
        )
    }
    // When the last press of the main button came: a second soon after it makes a double click.
    val lastPress = remember { arrayOfNulls<Long>(1) }
    val opens = Modifier.pointerPresses(Unit) { step ->
        if (step.kind != StepKind.PRESS || !step.buttons.isPrimaryPressed) return@pointerPresses
        val at = step.uptimeMillis
        val twice = lastPress[0]?.let { at - it <= viewConfiguration.doubleTapTimeoutMillis } == true
        lastPress[0] = at.takeIf { !twice }
        // The first click of the two opened or closed its range: a double click only renames.
        toggle()
        if (twice) {
            step.consume()
            renaming = true
        }
    }
    val menu = {
        listOfNotNull(
            MenuItem(Language.spoken.rename(), DittoIcons.Edit) { renaming = true },
            MenuItem(Language.spoken.resolve(), Icons.Outlined.Calculate) { session.resolveParameter(scope, parameter.name) }
                .takeIf { !isNumber(parameter.expression) },
            MenuItem(Language.spoken.remove(), DittoIcons.Delete, deletes = true) { session.removeParameter(scope, parameter.name) },
        )
    }
    ContextMenu(menu, modifier.testTag("$PARAMETER_NAME:${parameter.name}")) {
        Text(
            parameter.name,
            opens.fillMaxWidth(),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Marks a parameter's name, with its menu, and the field it is renamed in. */
const val PARAMETER_NAME = "parameter-name"
const val PARAMETER_RENAME = "parameter-rename"
