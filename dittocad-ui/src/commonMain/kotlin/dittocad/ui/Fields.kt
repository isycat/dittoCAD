package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.components.HoverTooltip
import dittocad.code.Checked
import dittocad.code.ExactQuantity
import dittocad.code.exactly
import dittocad.code.parseMaths
import dittocad.code.toMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.withUnitsWritten
import dittocad.model.evaluation.evaluateExpression
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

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
    val look = FieldLook(code, invalid, trailing, placeholder, end)
    val interaction = remember { MutableInteractionSource() }
    val style = look.style()
    val typing = LocalTyping.current
    // Focused, it selects what it holds, as every field does, the caret the click puts down giving way to that.
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    var selectingSince by remember { mutableStateOf<TimeMark?>(null) }
    val slowClicks = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Release && selectingSince != null) selectingSince = TimeSource.Monotonic.markNow()
            }
        }
    }
    val shown = if (field.text == value) field else TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        shown,
        onValueChange = { next ->
            val placing = selectingSince?.let { it.elapsedNow() < SELECTING } == true && next.text == shown.text
            field = if (placing) next.copy(selection = TextRange(0, next.text.length)) else next
            if (!placing) selectingSince = null
            if (next.text != shown.text) onValueChange(next.text)
        },
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        singleLine = singleLine,
        interactionSource = interaction,
        modifier = modifier.hoverable(interaction).then(slowClicks).onFocusChanged { state ->
            typing(state.isFocused)
            val whole = shown.selection.let { it.min == 0 && it.max == shown.text.length }
            if (state.isFocused && selectingSince == null && !whole) {
                field = shown.copy(selection = TextRange(0, shown.text.length))
                selectingSince = TimeSource.Monotonic.markNow()
            }
            if (!state.isFocused) field = shown.copy(selection = TextRange(shown.text.length))
        },
        decorationBox = { inner -> FieldFrame(look, interaction, value.isEmpty(), inner) },
    )
}

/** [Field] for a value whose caret and selection matter, as [NumberField]'s do, its text drawn through [transformation]. */
@Composable
fun Field(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    look: FieldLook = FieldLook(),
    transformation: VisualTransformation = VisualTransformation.None,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val typing = LocalTyping.current
    BasicTextField(
        value,
        onValueChange = onValueChange,
        textStyle = look.style(),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        singleLine = true,
        interactionSource = interaction,
        visualTransformation = transformation,
        onTextLayout = onTextLayout,
        modifier = modifier.hoverable(interaction).onFocusChanged { typing(it.isFocused) },
        decorationBox = { inner -> FieldFrame(look, interaction, value.text.isEmpty(), inner) },
    )
}

/** How a field looks besides its text: monospaced for [code], outlined when [invalid], and what shows at its end. */
class FieldLook(
    val code: Boolean = false,
    val invalid: Boolean = false,
    val trailing: String? = null,
    val placeholder: String? = null,
    val end: (@Composable () -> Unit)? = null,
) {
    @Composable
    fun style(): TextStyle = MaterialTheme.typography.bodyMedium.copy(
        color = MaterialTheme.colorScheme.onSurface,
        fontFamily = if (code) FontFamily.Monospace else null,
    )
}

/** A field's frame round its text: filled, outlined under the pointer, in the accent while focused, in the error colour while invalid. */
@Composable
private fun FieldFrame(look: FieldLook, interaction: MutableInteractionSource, empty: Boolean, inner: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pointed by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val outline = when {
        look.invalid -> colors.error
        focused -> colors.primary
        pointed -> colors.outlineVariant
        else -> Color.Transparent
    }
    Row(
        Modifier.background(colors.surfaceContainerHigh, MaterialTheme.shapes.small)
            .border(1.dp, outline, MaterialTheme.shapes.small)
            .heightIn(min = FIELD_HEIGHT)
            .padding(horizontal = FIELD_INSET, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (empty && look.placeholder != null) Text(look.placeholder, style = look.style().copy(color = colors.onSurfaceVariant))
            inner()
        }
        look.trailing?.let { Caption(it, Modifier.padding(start = 8.dp)) }
        look.end?.invoke()
    }
}

/** Goes to the parameter a name in a value box names, as Ctrl+click or Ctrl+Enter on it asks; false where it names none. */
val LocalGoToParameter = staticCompositionLocalOf<(String) -> Boolean> { { false } }

/** The names of the part's parameters, which a value shows as links to them. */
val LocalParameterNames = compositionLocalOf<Set<String>> { emptySet() }

/** A value's text with each name of one of [names] drawn as a link, in [colour] and underlined: Ctrl+click goes to it. */
private data class ParameterLinks(val names: Set<String>, val colour: Color, val lit: IntRange? = null) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val linked = AnnotatedString.Builder(text).apply {
            NAME.findAll(text.text).filter { it.value in names }.forEach {
                addStyle(SpanStyle(color = colour, textDecoration = TextDecoration.Underline), it.range.first, it.range.last + 1)
            }
            // The name under the pointer while Ctrl is held: what a click goes to.
            lit?.takeIf { it.last < text.length }?.let {
                addStyle(
                    SpanStyle(background = colour.copy(alpha = LIT_NAME)),
                    it.first,
                    it.last + 1,
                )
            }
        }.toAnnotatedString()
        return TransformedText(linked, OffsetMapping.Identity)
    }
}

/** The name the caret at [at] is in or touches in [text], or null where it is on none. */
fun nameAt(text: String, at: Int): String? = NAME.findAll(text).firstOrNull { at in it.range.first..it.range.last + 1 }?.value

private val NAME = Regex("""[A-Za-z_][A-Za-z0-9_]*""")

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
    var value by remember(definition) { mutableStateOf(TextFieldValue(definition)) }
    // When the field took the keyboard, while the click that gave it may still be putting its caret down.
    var selectingSince by remember { mutableStateOf<TimeMark?>(null) }
    val text = value.text
    val home = LocalHome.current
    val goTo = LocalGoToParameter.current
    val result = check(text)

    // Ctrl+click on a name goes to it once the click has put the caret there.
    var ctrlClicked by remember { mutableStateOf(false) }
    // With Ctrl held, the parameter's name under the pointer, found on the text as laid out.
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var lit by remember { mutableStateOf<IntRange?>(null) }
    val names = LocalParameterNames.current
    val inset = with(LocalDensity.current) { FIELD_INSET.toPx() }
    val ctrlClicks = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.keyboardModifiers.isCtrlPressed) ctrlClicked = true
                // The click that focused it puts its caret down as it is let go, however long it was held.
                if (event.type == PointerEventType.Release && selectingSince != null) selectingSince = TimeSource.Monotonic.markNow()
                val at = event.changes.first().position
                lit = layout?.takeIf { event.keyboardModifiers.isCtrlPressed && event.type != PointerEventType.Exit }?.let { laid ->
                    val offset = laid.getOffsetForPosition(Offset(at.x - inset, laid.size.height / 2f))
                    NAME.findAll(value.text).firstOrNull { it.value in names && offset in it.range.first..it.range.last + 1 }?.range
                }
            }
        }
    }.pointerHoverIcon(if (lit != null) PointerIcon.Hand else PointerIcon.Text, overrideDescendants = true)

    // What was last taken from it, until its definition changes.
    var taken by remember(definition) { mutableStateOf<String?>(null) }

    // Checked again at the moment it is taken: Escape may have put the definition back since the last composition.
    // Only Enter takes the definition unchanged; leaving the field never does.
    fun commit(entered: Boolean) {
        val now = check(value.text) as? FieldCheck.Valid ?: return
        // Taken once: leaving the field after Enter, before the new definition comes back, takes nothing again.
        val changed = now.definition != definition && now.definition != taken
        val again = entered && takesUnchanged && taken == null
        if (changed || again) {
            taken = now.definition
            onCommit(now.definition)
        }
    }
    val keys = Modifier.valueKeys(
        home,
        take = { ctrl -> if (!(ctrl && nameAt(value.text, value.selection.start)?.let(goTo) == true)) commit(entered = true) },
        putBack = { value = TextFieldValue(definition) },
    )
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
                value,
                { next ->
                    // Just focused, the caret the click put down gives way to the value selected, but for Ctrl+click.
                    val placing = selectingSince?.let { it.elapsedNow() < SELECTING } == true && next.text == value.text && !ctrlClicked
                    value = if (placing) next.copy(selection = valueRange(next.text)) else next
                    if (next.text != value.text || !placing) selectingSince = null
                    if (ctrlClicked) {
                        ctrlClicked = false
                        nameAt(next.text, next.selection.start)?.let(goTo)
                    }
                },
                Modifier.weight(1f).testTag("$NUMBER_FIELD:$label").then(keys).then(ctrlClicks).onFocusChanged { state ->
                    if (focused && !state.isFocused) {
                        if (result is FieldCheck.Valid) commit(entered = false) else value = TextFieldValue(definition)
                        // Let go, it keeps no selection.
                        value = value.copy(selection = TextRange(value.text.length))
                    }
                    if (!focused && state.isFocused) {
                        value = value.copy(selection = valueRange(value.text))
                        selectingSince = TimeSource.Monotonic.markNow()
                    }
                    focused = state.isFocused
                },
                FieldLook(
                    invalid = result is FieldCheck.Invalid,
                    trailing = (result as? FieldCheck.Valid)?.shown?.let {
                        "= $it"
                    },
                    end = action,
                ),
                ParameterLinks(names, MaterialTheme.colorScheme.primary, lit),
                onTextLayout = { layout = it },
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
        // A parameter's name selected in the value: a small Go beside the field takes the user to it.
        val selected = value.selection.takeIf { focused && !it.collapsed }?.let { value.text.substring(it.min, it.max).trim() }
        if (selected != null && selected in LocalParameterNames.current) GoTo(selected) { goTo(selected) }
    }
}

/** What focusing a value selects in [text]: all of it but a trailing space and unit, as "18" of "18 mm". */
internal fun valueRange(text: String): TextRange =
    TRAILING_UNIT.matchEntire(text)?.groups?.get(1)?.range?.let { TextRange(it.first, it.last + 1) } ?: TextRange(0, text.length)

// A value with a unit after a space, the value first.
private val TRAILING_UNIT = Regex("""(.*\S)\s+[A-Za-z°µ]+""")

// How long after a field takes the keyboard the click that focused it may still be putting its caret down.
private val SELECTING = 500.milliseconds

/** A small button above the end of the field that goes to parameter [name]; it never takes the keyboard. */
@Composable
private fun GoTo(name: String, go: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Popup(alignment = Alignment.TopEnd, offset = IntOffset(0, GO_LIFT), properties = PopupProperties(focusable = false)) {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primary, shadowElevation = 4.dp) {
                Text(
                    "Go to $name",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = go).testTag(GO_TO)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** Marks the button that goes to a parameter selected in a value. */
const val GO_TO = "go-to"

// How strongly a parameter's name under the pointer lights while Ctrl is held.
private const val LIT_NAME = 0.22f

// How far above the field's foot the Go button sits, in pixels: over the field's own line.
private const val GO_LIFT = -64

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
                dimension != null && value.dimension != dimension -> FieldCheck.Invalid("this is ${value.dimension}; $dimension is wanted")
                else -> {
                    // Written from the exact value where there is one, the parameters' from [exact]: 0.1 + 0.2 is 0.3.
                    val exactly = parseMaths(definition).valueOrNull()?.exactly(exact::get)
                    val shown = exactly?.written(Units.shown) ?: value.written(Units.shown)
                    FieldCheck.Valid(shown.takeIf { it != text.trim() }, definition)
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
internal val CHOICE_HEIGHT = 28.dp
private val CHOICE_ICON = 18.dp
