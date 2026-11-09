package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.code.Checked
import dittocad.code.parseMaths
import dittocad.code.toMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.withUnitsWritten
import dittocad.model.evaluation.evaluateExpression
import dittocad.numbers.Notation
import dittocad.code.units.Unit as MeasureUnit

/** Tells the window whether a text field has the keyboard, so keys bound without a modifier leave typing alone. */
val LocalTyping = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/** A section heading in a panel, in the accent, as cardSTUDIO's. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.primary,
    modifier = modifier.padding(top = 14.dp, bottom = 6.dp),
)

@Composable
fun Caption(text: String, modifier: Modifier = Modifier) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)

/**
 * A text field: filled a shade above the panel, outlined under the pointer, in the accent while it has the keyboard
 * and in the error colour while [invalid]. [placeholder] shows while it is empty; [trailing] is a note at its end, as
 * what the text comes to, and [end] anything else that belongs there.
 */
@Composable
fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    code: Boolean = false,
    singleLine: Boolean = true,
    invalid: Boolean = false,
    trailing: String? = null,
    placeholder: String? = null,
    end: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val typing = LocalTyping.current
    val interaction = remember { MutableInteractionSource() }
    val pointed by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val outline = when {
        invalid -> colors.error
        focused -> colors.primary
        pointed -> colors.outlineVariant
        else -> Color.Transparent
    }
    val style = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontFamily = if (code) FontFamily.Monospace else null)
    BasicTextField(
        value,
        onValueChange = onValueChange,
        textStyle = style,
        cursorBrush = SolidColor(colors.primary),
        singleLine = singleLine,
        interactionSource = interaction,
        modifier = modifier.hoverable(interaction).onFocusChanged { typing(it.isFocused) },
        decorationBox = { inner ->
            Row(
                Modifier.background(colors.surfaceContainerHigh, MaterialTheme.shapes.small)
                    .border(1.dp, outline, MaterialTheme.shapes.small)
                    .heightIn(min = FIELD_HEIGHT)
                    .padding(horizontal = FIELD_INSET, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty() && placeholder != null) Text(placeholder, style = style.copy(color = colors.onSurfaceVariant))
                    inner()
                }
                trailing?.let { Caption(it, Modifier.padding(start = 8.dp)) }
                end?.invoke()
            }
        },
    )
}

// Every field is this tall at least, with its text this far in from its sides.
private val FIELD_HEIGHT = 30.dp
private val FIELD_INSET = 8.dp

/** Whether what is typed in a field can be taken, and what it comes to. */
sealed interface FieldCheck {
    /**
     * It can be taken, and is kept as [definition]: what was typed, with a bare number's unit written out. [shown] is
     * what it evaluates to, where that says more than what was typed.
     */
    data class Valid(val shown: String?, val definition: String) : FieldCheck

    data class Invalid(val reason: String) : FieldCheck
}

/**
 * The one field for a number: it holds the [definition] as typed, checks what is typed as it is typed, shows what it
 * evaluates to beside it, and never replaces the definition with its value. Enter or leaving the field takes what is
 * typed when it checks, and with [takesUnchanged] even when it is the definition as given; Escape puts the definition
 * back.
 */
@Composable
fun NumberField(
    label: String,
    definition: String,
    check: (String) -> FieldCheck,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    takesUnchanged: Boolean = false,
) {
    var text by remember(definition) { mutableStateOf(definition) }
    val home = LocalHome.current
    val result = check(text)

    // Checked again at the moment it is taken: Escape may have put the definition back since the last composition.
    // Only Enter takes the definition unchanged; leaving the field never does.
    fun commit(entered: Boolean) {
        val now = check(text) as? FieldCheck.Valid ?: return
        val changed = now.definition != definition
        if (changed || (entered && takesUnchanged)) onCommit(now.definition)
    }
    val keys = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.Enter -> {
                commit(entered = true)
                true
            }
            Key.Escape -> {
                text = definition
                home?.requestFocus()
                true
            }
            else -> false
        }
    }
    var focused by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(LABEL_WIDTH).padding(end = 8.dp),
            )
            Field(
                text,
                { text = it },
                Modifier.weight(1f).testTag("$NUMBER_FIELD:$label").then(keys).onFocusChanged { state ->
                    if (focused && !state.isFocused) {
                        if (result is FieldCheck.Valid) commit(entered = false) else text = definition
                    }
                    focused = state.isFocused
                },
                invalid = result is FieldCheck.Invalid,
                trailing = (result as? FieldCheck.Valid)?.shown?.let { "= $it" },
            )
            action?.invoke()
        }
        (result as? FieldCheck.Invalid)?.let {
            Text(
                it.reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = LABEL_WIDTH, top = 2.dp),
            )
        }
    }
}

/** Marks each number field, by its label. */
const val NUMBER_FIELD = "number-field"

/** Checks an expression against [parameters], wanting a quantity of [dimension], or of any dimension when that is null. */
fun expressionCheck(parameters: Map<String, Quantity>, dimension: Dimension?): (String) -> FieldCheck = { text ->
    val definition = definitionOf(text, dimension, parameters)
    when (val evaluated = evaluateExpression(definition, parameters)) {
        is Checked.Rejected -> FieldCheck.Invalid(evaluated.diagnostics.first().message)
        is Checked.Accepted -> {
            val value = evaluated.value
            when {
                dimension != null && value.dimension != dimension -> FieldCheck.Invalid("this is ${value.dimension}; $dimension is wanted")
                else -> FieldCheck.Valid(value.written(Notation.DEFAULT).takeIf { it != text.trim() }, definition)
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
    val unit = unitTakenFor(dimension)
    if (unit != null && BARE_NUMBER.matches(typed)) return "$typed ${unit.symbol}"
    val read = parseMaths(typed).valueOrNull() ?: return typed
    val written = read.withUnitsWritten(parameters::get, ::unitTakenFor)
    return if (written == read) typed else written.toMaths()
}

/** The unit a number written without one is taken in, where a quantity of [dimension] is wanted. */
private fun unitTakenFor(dimension: Dimension?): MeasureUnit? = when (dimension) {
    Dimension.LENGTH -> MeasureUnit.MILLIMETRE
    Dimension.ANGLE -> MeasureUnit.DEGREE
    else -> null
}

// A number written on its own: a sign, digits with a decimal point or not, and an exponent.
private val BARE_NUMBER = Regex("""[+-]?(\d+(\.\d*)?|\.\d+)([eE][+-]?\d+)?""")

/** One of [options], chosen by a row of buttons joined into one, the chosen one filled. */
@Composable
fun <T> Choice(
    label: String,
    options: List<T>,
    chosen: T,
    name: (T) -> String,
    icon: ((T) -> ImageVector)? = null,
    onChoose: (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
        Row(
            Modifier.weight(1f).border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small),
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            options.forEach { option ->
                Surface(
                    onClick = { if (option != chosen) onChoose(option) },
                    color = if (option == chosen) colors.secondaryContainer else colors.surfaceContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.weight(1f).height(CHOICE_HEIGHT),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        val tint = if (option == chosen) colors.onSecondaryContainer else colors.onSurfaceVariant
                        val drawn = icon?.invoke(option)
                        if (drawn == null) {
                            Text(name(option), style = MaterialTheme.typography.labelMedium, color = tint)
                        } else {
                            // An option drawn as its icon says its name under the pointer, as a panel button does.
                            HoverTooltip(tooltip = { Tip(name(option)) }) {
                                Icon(drawn, name(option), Modifier.size(CHOICE_ICON), tint = tint)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The width of the labels before fields and choices, so they line up down a panel. */
val LABEL_WIDTH = 84.dp
private val CHOICE_HEIGHT = 28.dp
private val CHOICE_ICON = 18.dp
