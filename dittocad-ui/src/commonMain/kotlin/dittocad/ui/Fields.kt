package dittocad.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dittocad.model.code.Checked
import dittocad.model.evaluation.evaluateExpression
import dittocad.model.units.Dimension
import dittocad.model.units.Quantity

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

/** A text field as cardSTUDIO's: outlined and rounded, with a caret in the accent; [invalid] outlines it in the error colour. */
@Composable
fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    code: Boolean = false,
    singleLine: Boolean = true,
    invalid: Boolean = false,
    trailing: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val typing = LocalTyping.current
    val style = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontFamily = if (code) FontFamily.Monospace else null)
    BasicTextField(
        value,
        onValueChange = onValueChange,
        textStyle = style,
        cursorBrush = SolidColor(colors.primary),
        singleLine = singleLine,
        modifier = modifier.onFocusChanged { typing(it.isFocused) },
        decorationBox = { inner ->
            Row(
                Modifier.border(1.dp, if (invalid) colors.error else colors.outlineVariant, MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { inner() }
                trailing?.let { Caption(it, Modifier.padding(start = 8.dp)) }
            }
        },
    )
}

/** Whether what is typed in a field can be taken, and what it comes to. */
sealed interface FieldCheck {
    /** It can be taken; [shown] is what it evaluates to, where that says more than what was typed. */
    data class Valid(val shown: String?) : FieldCheck

    data class Invalid(val reason: String) : FieldCheck
}

/**
 * The one field for a number: it holds the [definition] as typed, checks what is typed as it is typed, shows what it
 * evaluates to beside it, and never replaces the definition with its value. Enter or leaving the field takes what is
 * typed when it checks; Escape puts the definition back.
 */
@Composable
fun NumberField(
    label: String,
    definition: String,
    check: (String) -> FieldCheck,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember(definition) { mutableStateOf(definition) }
    val home = LocalHome.current
    val result = check(text)
    fun commit() {
        if (text.trim() != definition && result is FieldCheck.Valid) onCommit(text.trim())
    }
    val keys = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.Enter -> {
                commit()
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
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
            Field(
                text,
                { text = it },
                Modifier.weight(1f).testTag("$NUMBER_FIELD:$label").then(keys).onFocusChanged { state ->
                    if (focused && !state.isFocused) {
                        if (result is FieldCheck.Valid) commit() else text = definition
                    }
                    focused = state.isFocused
                },
                invalid = result is FieldCheck.Invalid,
                trailing = (result as? FieldCheck.Valid)?.shown?.let { "= $it" },
            )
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
    when (val evaluated = evaluateExpression(text, parameters)) {
        is Checked.Rejected -> FieldCheck.Invalid(evaluated.diagnostic.message)
        is Checked.Accepted -> {
            val value = evaluated.value
            when {
                dimension != null && value.dimension != dimension -> FieldCheck.Invalid("this is ${value.dimension}; $dimension is wanted")
                else -> FieldCheck.Valid(value.toString().takeIf { it != text.trim() })
            }
        }
    }
}

/** One of [options], chosen by a row of buttons joined into one, the chosen one filled. */
@Composable
fun <T> Choice(label: String, options: List<T>, chosen: T, name: (T) -> String, onChoose: (T) -> Unit) {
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
                        Text(
                            name(option),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (option == chosen) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** The width of the labels before fields and choices, so they line up down a panel. */
val LABEL_WIDTH = 84.dp
private val CHOICE_HEIGHT = 28.dp
