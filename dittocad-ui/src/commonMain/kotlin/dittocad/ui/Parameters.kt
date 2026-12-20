package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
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
fun ParametersSection(session: Session, scope: ParameterScope = ParameterScope.OfPart(session.active)) {
    val values = session.valuesFor(scope)
    val exact = session.exactFor(scope)
    var adding by remember(scope) { mutableStateOf(false) }
    val naming = remember { FocusRequester() }
    val ofDocument = scope == ParameterScope.OfDocument
    Heading(if (ofDocument) Language.spoken.documentParameters() else Language.spoken.parameters()) {
        Box(Modifier.testTag(if (ofDocument) ADD_DOCUMENT_PARAMETER else ADD_PARAMETER)) {
            PanelButton(Icons.Outlined.Add, if (ofDocument) Language.spoken.addDocumentParameter() else Language.spoken.addParameter()) {
                if (adding) naming.requestFocus() else adding = true
            }
        }
    }
    session.parametersOf(scope).forEach { ParameterRow(session, scope, it, values, exact) }
    if (adding) NewParameterRow(session, scope, values, exact, naming) { adding = false }
}

@Composable
private fun ParameterRow(
    session: Session,
    scope: ParameterScope,
    parameter: Parameter,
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
    // Why the name being typed over it cannot be taken, shown under the row while it is renamed.
    var renameProblem by remember { mutableStateOf<String?>(null) }
    // Its least and most values, opened from its name as an accordion (owner, 2026-11-30).
    var ranged by remember(parameter.name) { mutableStateOf(false) }
    Column(Modifier.hoverable(pointer).testTag("$PARAMETER_ROW:${parameter.name}")) {
        NumberField(
            parameter.name,
            parameter.expression,
            // A bare number keeps the parameter what it is: a length stays a length.
            expressionCheck(
                values - parameter.name,
                values[parameter.name]?.dimension?.takeIf { it != Dimension.NONE },
                exact - parameter.name,
            ),
            { session.setParameter(scope, parameter.name, it) },
            Modifier.focusRequester(focus),
            name = { place -> ParameterName(session, scope, parameter, place, { ranged = !ranged }) { renameProblem = it } },
            slider = session.parameterSlider(scope, parameter, values),
            // Remove and the lock, and Resolve where it is worked out: the value never has less room than they take.
            actionWidth = IN_FIELD_ROOM * (if (isNumber(parameter.expression)) 2 else 3),
            action = {
                // Their room is kept while they are hidden, so the field never changes size as the pointer comes and goes.
                if (!isNumber(parameter.expression)) {
                    InFieldButton(Icons.Outlined.Calculate, "Resolve ${parameter.name}", pointed) {
                        session.resolveParameter(scope, parameter.name)
                    }
                }
                InFieldButton(Icons.Outlined.Close, "Remove ${parameter.name}", pointed) {
                    session.removeParameter(scope, parameter.name)
                }
                // Last, so the buttons that come under the pointer open to its left and it never moves from under it.
                ParameterLock(session, scope, parameter)
            },
        )
        if (ranged) ParameterRange(session, scope, parameter, values, exact)
        renameProblem?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = LABEL_WIDTH, bottom = 3.dp).testTag(PARAMETER_RENAME_PROBLEM),
            )
        }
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
private fun NewParameterRow(
    session: Session,
    scope: ParameterScope,
    values: Map<String, Quantity>,
    exact: Map<String, ExactQuantity>,
    naming: FocusRequester,
    closes: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var unit by remember { mutableIntStateOf(0) }
    val valuing = remember { FocusRequester() }
    LaunchedEffect(Unit) { naming.requestFocus() }
    val kind = NewUnit.entries[unit]
    val check = value.takeIf { it.isNotBlank() }?.let { expressionCheck(values, kind.dimension, exact)(it) }
    val problem = when {
        session.parametersOf(scope).any { it.name == name } -> Language.spoken.isAlreadyAParameter(name)
        else -> (check as? FieldCheck.Invalid)?.reason
    }

    // Whether it was added, the row then gone.
    fun add(): Boolean {
        val valid = check as? FieldCheck.Valid
        val adds = valid != null && name.isNotEmpty() && problem == null
        if (valid != null && adds) {
            session.setParameter(scope, name, valid.definition)
            closes()
        }
        return adds
    }

    val home = LocalHome.current
    fun keys(enter: () -> Unit) = Modifier.valueKeys(home, take = { enter() }, putBack = closes)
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
                invalid = session.parametersOf(scope).any { it.name == name },
                placeholder = Language.spoken.name(),
            )
            Field(
                value,
                { value = it },
                Modifier.weight(1f).focusRequester(valuing).testTag(NEW_PARAMETER_VALUE).then(keys { if (add()) home?.requestFocus() }),
                invalid = check is FieldCheck.Invalid,
                placeholder = Language.spoken.value(),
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

/**
 * Whether [parameter] is locked, always shown in its field: a closed lock, where only editing it changes it, or an open
 * one, which dragging changes too. A click turns one into the other, one undo step.
 */
@Composable
private fun ParameterLock(session: Session, scope: ParameterScope, parameter: Parameter) {
    val drivable = parameter.drivable
    val description = if (drivable) unlockedTip(parameter.name) else lockedTip(parameter.name)
    val colors = MaterialTheme.colorScheme
    HoverTooltip(tooltip = { Tip(description) }) {
        // As large as the field lets it be, without making it taller; locked in the accent locks are drawn in, open in the
        // colour a value that changes is.
        Box(
            Modifier.testTag("$PARAMETER_LOCK:${parameter.name}").padding(start = 4.dp).size(IN_FIELD).clip(CircleShape)
                .pointerTarget().clickable { session.setParameterDrivable(scope, parameter.name, !drivable) }
                .pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (drivable) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                null,
                Modifier.size(LOCK_ICON),
                tint = if (drivable) colors.primary else colors.onSurface,
            )
        }
    }
}

/** What a locked parameter's lock says. */
internal fun lockedTip(name: String): String = Language.spoken.lockedDraggingNeverChangesClickTo(name)

/** What a drivable parameter's open lock says. */
internal fun unlockedTip(name: String): String = Language.spoken.drivableDraggingChangesClickToLock(name)

/** Tags each parameter's lock, by the parameter's name after a colon. */
const val PARAMETER_LOCK = "parameter-lock"

/** A button small enough to sit inside a field without making it taller. */
@Composable
private fun InFieldButton(icon: ImageVector, description: String, shown: Boolean, onClick: () -> Unit) {
    // Hidden, it keeps its room and is nothing to point at or click.
    if (!shown) return Spacer(Modifier.padding(start = 4.dp).size(IN_FIELD))
    HoverTooltip(tooltip = { Tip(description) }) {
        Box(
            Modifier.padding(start = 4.dp).size(IN_FIELD).clip(CircleShape).pointerTarget().clickable(onClick = onClick)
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
private val IN_FIELD = 20.dp

// What each button in a field takes, with the gap before it.
private val IN_FIELD_ROOM = IN_FIELD + 4.dp
private val IN_FIELD_ICON = 14.dp

// A parameter's lock, larger than the field's other buttons, in the same room.
private val LOCK_ICON = 18.dp

/** Whether [expression] is a number as typed, with its unit and sign: nothing is left to resolve in it. */
private fun isNumber(expression: String): Boolean = parseMaths(expression).valueOrNull().let { read ->
    read is Expression.Literal || (read is Expression.Negation && read.operand is Expression.Literal)
}

/**
 * A parameter's name, with its own menu on the right button, as everything named has (regression case 278): Rename, which
 * turns the name into a field holding it selected, checked as it is typed, taken by Enter or by leaving it, and put
 * back by Escape; Resolve, where its value is an expression; and Remove. A click on the name opens or closes its min and max ([toggle]); a double click on it renames it as
 * Rename does (report 348). Why a typed name cannot be taken goes to [problem] as it is typed, null while it can.
 */
@Composable
private fun ParameterName(
    session: Session,
    scope: ParameterScope,
    parameter: Parameter,
    modifier: Modifier,
    toggle: () -> Unit,
    problem: (String?) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    if (renaming) {
        return ParameterRenameField(session, scope, parameter.name, modifier, problem) {
            renaming = false
            problem(null)
        }
    }
    // When the last press of the main button came: a second soon after it makes a double click.
    val lastPress = remember { arrayOfNulls<Long>(1) }
    val opens = Modifier.pointerPresses(Unit) { step ->
        if (step.kind != StepKind.PRESS) return@pointerPresses
        if (step.buttons.isSecondaryPressed) {
            step.consume()
            menu = true
        } else if (step.buttons.isPrimaryPressed) {
            val at = step.uptimeMillis
            if (lastPress[0]?.let { at - it <= viewConfiguration.doubleTapTimeoutMillis } == true) {
                step.consume()
                lastPress[0] = null
                // The first click of the two opened or closed its min and max: a double click only renames.
                toggle()
                renaming = true
            } else {
                lastPress[0] = at
                toggle()
            }
        }
    }
    Box(modifier.then(opens).testTag("$PARAMETER_NAME:${parameter.name}")) {
        Text(parameter.name, style = MaterialTheme.typography.bodyMedium)
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            ClosesOnEscape { menu = false }
            MenuRow(Language.spoken.rename(), {
                menu = false
                renaming = true
            }, leading = { Icon(Icons.Outlined.DriveFileRenameOutline, null, Modifier.size(MENU_ICON)) })
            if (!isNumber(parameter.expression)) {
                MenuRow(Language.spoken.resolve(), {
                    menu = false
                    session.resolveParameter(scope, parameter.name)
                }, leading = {
                    Icon(Icons.Outlined.Calculate, null, Modifier.size(MENU_ICON))
                })
            }
            MenuRow(Language.spoken.remove(), {
                menu = false
                session.removeParameter(scope, parameter.name)
            }, leading = {
                Icon(Icons.Outlined.Close, null, Modifier.size(MENU_ICON))
            })
        }
    }
}

/** [from]'s name in a field, all of it selected, to rename the parameter to what is typed where that is a name it can take. */
@Composable
private fun ParameterRenameField(
    session: Session,
    scope: ParameterScope,
    from: String,
    modifier: Modifier,
    shows: (String?) -> Unit,
    done: () -> Unit,
) {
    var value by remember { mutableStateOf(TextFieldValue(from, TextRange(0, from.length))) }
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val to = value.text.trim()
    val problem = if (to == from) null else session.parameterRenameProblem(scope, from, to)
    LaunchedEffect(problem) { shows(problem) }
    // Once taken or put back, the field is done with: the focus it loses as it goes takes nothing (Escape renamed).
    var over by remember { mutableStateOf(false) }
    fun finish(taking: Boolean) {
        if (over) return
        over = true
        if (taking && to != from && problem == null) session.renameParameter(scope, from, to)
        done()
    }
    fun take() = finish(taking = true)
    val home = LocalHome.current
    Field(
        value,
        { value = it },
        modifier.focusRequester(focus).valueKeys(
            home,
            take = { if (problem == null) take() },
            putBack = { finish(taking = false) },
            refused = { problem != null },
        )
            .testTag(PARAMETER_RENAME)
            .onFocusChanged { state ->
                // Leaving takes the name where it can be taken, and puts it back where it cannot.
                if (focused && !state.isFocused) finish(taking = problem == null)
                focused = state.isFocused
            },
        FieldLook(invalid = problem != null),
    )
}

/** Marks a parameter's name, with its menu, the field it is renamed in, and why what is typed there cannot be taken. */
const val PARAMETER_NAME = "parameter-name"
const val PARAMETER_RENAME = "parameter-rename"
const val PARAMETER_RENAME_PROBLEM = "parameter-rename-problem"
