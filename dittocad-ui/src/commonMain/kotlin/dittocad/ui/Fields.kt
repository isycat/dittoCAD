package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Limits
import com.isycat.compose.ditto.PropertyRow
import dittocad.code.Checked
import dittocad.code.ExactQuantity
import dittocad.code.exactly
import dittocad.code.parseMaths
import dittocad.code.toMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.withUnitsWritten
import dittocad.model.evaluation.evaluateExpression
import com.isycat.compose.ditto.NumberField as SharedNumberField

/** Tells the window whether a text field has the keyboard, so keys bound without a modifier leave typing alone. */
val LocalTyping = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/** The name of a group of rows inside a panel, with what adds to the group at its end. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier, actions: (@Composable RowScope.() -> Unit)? = null) = Row(
    modifier.fillMaxWidth().heightIn(min = FIELD_HEIGHT),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.weight(1f).semantics { heading() }.testTag(HEADING),
    )
    actions?.invoke(this)
}

@Composable
fun Caption(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

// Every field is this tall at least.
internal val FIELD_HEIGHT: Dp
    @Composable @ReadOnlyComposable
    get() = Ditto.sizes.control

/** The room above and below each row of an inspector: a field's, a choice's, a switch's. */
internal val ROW_GAP = 3.dp

/** Whether what is typed in a field can be taken, and what it comes to. */
sealed interface FieldCheck {
    /**
     * It can be taken, and is kept as [definition]: what was typed, with a bare number's unit written out. [shown] is
     * what it evaluates to, where that says more than what was typed, and [value] the quantity itself, where it is one.
     */
    data class Valid(val shown: String?, val definition: String, val value: Quantity? = null) : FieldCheck

    data class Invalid(val reason: String) : FieldCheck
}

/**
 * The one row for a number: its [label], then the shared number field over its [definition], which [check] reads and
 * [onCommit] takes as typed. What is typed or dragged shows live and is one step to undo once it is kept. [limits] fill
 * the field like a slider, and [tip] says on the label what the number is.
 */
@Composable
fun NumberField(
    label: String,
    definition: String,
    check: (String) -> FieldCheck,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    limits: Limits? = null,
    tip: String = "",
) = PropertyRow(label, modifier, tip = tip) { ValueField(label, definition, check, onCommit, Modifier.weight(1f), placeholder, limits) }

/** The shared number field over a [definition], alone: see [NumberField]. */
@Composable
internal fun ValueField(
    label: String,
    definition: String,
    check: (String) -> FieldCheck,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    limits: Limits? = null,
    step: Double = 1.0,
    trail: (@Composable RowScope.() -> Unit)? = null,
) {
    val kept = rememberKeptValue(definition, check, onCommit = onCommit)
    val shown = kept.shown
    // Opened for what was just made: it takes the keyboard, its value selected; let go, nothing just made is open.
    val opening = LocalOpening.current?.takeIf { it.label == label }
    val focus = remember { FocusRequester() }
    var opened by remember { mutableStateOf(false) }
    var typedIn by remember { mutableStateOf(false) }
    if (opening != null) {
        LaunchedEffect(opening) {
            // A tool's panel leaves the keyboard where it is in the frame it appears.
            if (!focus.requestFocus()) {
                withFrameNanos {}
                focus.requestFocus()
            }
        }
    }
    val leaves = keyboardIn(
        entered = {
            opened = opening != null
            typedIn = true
        },
        left = {
            typedIn = false
            if (opened) opening?.close()
            opened = false
        },
    ).onPreviewKeyEvent { event ->
        // Open as its tool was made, one Escape takes the tool back, as the same value on the model does.
        val down = opened && event.type == KeyEventType.KeyDown
        if (down && event.key == Key.Escape) opening?.escaped?.invoke()
        if (down && event.key != Key.Escape && event.utf16CodePoint >= ' '.code) opening?.typing?.invoke()
        false
    }
    // The shared field takes a press by its number: with none, as where the picks differ, it is entered from here.
    val entered = if (shown.number == null) Modifier.taps(focus) { focus.requestFocus() } else Modifier
    SharedNumberField(
        shown.number,
        kept::set,
        label,
        modifier.focusRequester(focus).then(entered).then(leaves).leavesForHistory().typingField {
            it.hasFocus
        }.keepsItsProduct(shown.sum).testTag("$NUMBER_FIELD:$label"),
        unit = shown.unit,
        onLive = kept::live,
        limits = limits,
        step = step,
        sum = shown.sum,
        onSum = kept::sum,
        maths = kept.maths,
        placeholder = placeholder,
        error = shown.wrong,
        onBack = kept::end,
        onBlank = if (check("") is FieldCheck.Valid) ({ onCommit("") }) else null,
        say = { kept.say(it, typedIn) },
        onEnter = entersAsValues(),
        trail = trail,
    )
}

/**
 * Holds a drag over [sum] back from the field where its last number is a factor, not an amount: dragged, the field adds
 * to that number what the whole changed by.
 */
@Composable
private fun Modifier.keepsItsProduct(sum: String?): Modifier = if (sum == null ||
    ENDS_IN_AMOUNT.containsMatchIn(sum)
) {
    this
} else {
    pointerSteps(sum) { step -> if (step.kind == StepKind.DRAGGED) claim() }
}

// A sum whose last number is added or taken away.
private val ENDS_IN_AMOUNT = Regex("""[+\-−]\s*[\d.,]+\s*[\p{L}°]*\s*$""")

/** Marks each number field, by its label. */
const val NUMBER_FIELD = "number-field"

/** Checks an expression against [parameters], wanting a quantity of [dimension], or of any dimension when that is null. */
fun expressionCheck(
    parameters: Map<String, Quantity>,
    dimension: Dimension?,
    exact: Map<String, ExactQuantity> = emptyMap(),
): (String) -> FieldCheck = { text ->
    val definition = definitionOf(text, dimension, parameters)
    when (val evaluated = evaluateExpression(definition, parameters)) {
        is Checked.Rejected -> FieldCheck.Invalid(evaluated.diagnostics.first().message)
        is Checked.Accepted -> {
            val value = evaluated.value
            when {
                dimension != null && value.dimension != dimension -> FieldCheck.Invalid(
                    Language.spoken.thisIsIsWanted2(value.dimension, dimension),
                )
                else -> {
                    // Written from the exact value where there is one, the parameters' from [exact]: 0.1 + 0.2 is 0.3.
                    val exactly = parseMaths(definition).valueOrNull()?.exactly(exact::get)
                    val shown = exactly?.written(Units.shown) ?: value.written(Units.shown)
                    FieldCheck.Valid(shown.takeIf { it != text.trim() }, definition, value)
                }
            }
        }
    }
}

/**
 * [text] as a field wanting [dimension] keeps it: a bare number is taken in the field's unit, written out, so 10 in a
 * length field is kept as 10 mm and 30 in an angle field as 30 deg. A bare number added to or taken from a length or
 * an angle is taken in its unit the same way, so `thickness + 5` is kept as `thickness + 5 mm`, with the values of
 * names from [parameters]. Anything else is kept as typed.
 */
fun definitionOf(text: String, dimension: Dimension?, parameters: Map<String, Quantity> = emptyMap()): String {
    val typed = text.trim()
    val unit = Units.takenFor(dimension)
    if (unit != null && BARE_NUMBER.matches(typed)) return "$typed ${unit.symbol}"
    val read = parseMaths(typed).valueOrNull() ?: return typed
    val written = read.withUnitsWritten(parameters::get, Units::takenFor)
    return if (written == read) typed else written.toMaths()
}

// A number written on its own: a sign, digits with a decimal point or not, and an exponent.
private val BARE_NUMBER = Regex("""[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?""")
