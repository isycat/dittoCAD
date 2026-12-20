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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.outerShadow
import dittocad.code.Checked
import dittocad.code.ExactQuantity
import dittocad.code.exactly
import dittocad.code.parseMaths
import dittocad.code.toMaths
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.code.withUnitsWritten
import dittocad.model.evaluation.evaluateExpression

/** Tells the window whether a text field has the keyboard, so keys bound without a modifier leave typing alone. */
val LocalTyping = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/**
 * A section heading in a panel: in the accent, bolder and larger than any label, field or item title under it, and
 * set off from what is above by a [Rule] across the whole panel, so it reads as the start of a section wherever it
 * stands (report 672). Its [actions], as Parameters' add button, stand at its end on its words' line, centred on them;
 * a heading with them or without is as tall, so nothing under it moves as they come and go.
 */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier, actions: (@Composable RowScope.() -> Unit)? = null) = Column(
    modifier.fillMaxWidth().padding(top = HEADING_ABOVE, bottom = HEADING_BELOW),
) {
    Rule()
    Row(
        Modifier.fillMaxWidth().padding(top = HEADING_RULE_GAP).heightIn(min = HEADING_LINE),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).semantics { heading() }.testTag(HEADING),
        )
        actions?.invoke(this)
    }
}

// Space above a heading's rule, between the rule and its words, and under them.
private val HEADING_ABOVE = 12.dp
private val HEADING_RULE_GAP = 8.dp
private val HEADING_BELOW = 6.dp
internal val HEADING_RULE = 1.dp

// A heading's line is as tall as a panel button, whether it has one or not.
private val HEADING_LINE = 28.dp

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
    val look = FieldLook(code, invalid, trailing, placeholder, end, lines = !singleLine)
    val interaction = remember { MutableInteractionSource() }
    val style = look.style()
    // Focused, it selects what it holds, as every field does, the caret the click puts down giving way to that.
    var field by remember { mutableStateOf(TextFieldValue(value)) }
    val click = remember { FocusClick() }
    var focused by remember { mutableStateOf(false) }
    // A value set from elsewhere is shown from its start, as a name longer than its box reads; typed in, from its end.
    val shown = if (field.text == value) field else TextFieldValue(value, TextRange(if (focused) value.length else 0))
    BasicTextField(
        shown,
        onValueChange = { next ->
            val placing = click.yields(next.text == shown.text)
            field = if (placing) next.copy(selection = TextRange(0, next.text.length)) else next
            if (next.text != shown.text) onValueChange(next.text)
        },
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        singleLine = singleLine,
        interactionSource = interaction,
        visualTransformation = if (code) VisualTransformation.None else UnitStyling(units = WRITTEN_UNITS),
        modifier = modifier.hoverable(interaction).then(click.watching()).typingField().onFocusChanged { state ->
            if (state.isFocused && !focused) {
                field = shown.copy(selection = TextRange(0, shown.text.length))
                click.focused()
            }
            if (!state.isFocused) field = shown.copy(selection = TextRange.Zero)
            focused = state.isFocused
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
    onTextPlaced: (LayoutCoordinates) -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val typing by interaction.collectIsFocusedAsState()
    // A value is drawn in the one style every value has, in the room its box leaves it, never cut away (see [fitValue]).
    var room by remember { mutableIntStateOf(0) }
    val measurer = rememberTextMeasurer()
    val style = look.style()
    val places = Units.decimals
    // The room is read where the shortening is worked out alone: the box resized as each step of a drag sets its value
    // composes nothing, unless what it shows changes.
    val shortened by remember(value.text, style, typing, look.atEnd, places) {
        derivedStateOf { if (look.atEnd && !typing) fitValue(value.text, style, room, measurer, places) else null }
    }
    BasicTextField(
        value,
        onValueChange = onValueChange,
        textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        singleLine = true,
        interactionSource = interaction,
        visualTransformation = UnitStyling(shortened?.let(::ShownShort) ?: transformation),
        onTextLayout = onTextLayout,
        modifier = modifier.hoverable(interaction).typingField(),
        decorationBox = { inner -> FieldFrame(look, interaction, value.text.isEmpty(), inner, onTextPlaced) { room = it } },
    )
}

/**
 * How a field looks besides its text: monospaced for [code], outlined when [invalid], and what shows at its end. A value
 * [atEnd] is as wide as it needs and stands at its end, its text against its right side, as numbers line up.
 */
class FieldLook(
    val code: Boolean = false,
    val invalid: Boolean = false,
    val trailing: String? = null,
    val placeholder: String? = null,
    val end: (@Composable () -> Unit)? = null,
    val atEnd: Boolean = false,
    /** Whether it holds several lines: its text then starts at its top, however tall it is, never in its middle. */
    val lines: Boolean = false,
    /** Where its value runs between a least and a most: the slider dragged inside the box. */
    val slider: InBoxSlider? = null,
    /**
     * The room the buttons at its [end] take: its value's own room is never narrower, so the middle of the box is always
     * on its value and a click there never lands on a button, however short the value.
     */
    val endWidth: Dp = 0.dp,
) {
    @Composable
    fun style(): TextStyle = MaterialTheme.typography.bodyMedium.let { body ->
        // The theme's own font for all but code: the same on every platform, so a value fits its box alike everywhere.
        body.copy(
            color = MaterialTheme.colorScheme.onSurface,
            fontFamily = if (code) FontFamily.Monospace else body.fontFamily,
            textAlign = if (atEnd) TextAlign.End else TextAlign.Start,
        )
    }

    /** This look for a value: see [atEnd]. */
    fun ofValue(): FieldLook = FieldLook(code, invalid, trailing, placeholder, end, atEnd = true, endWidth = endWidth)
}

/** A field's frame round its text: filled, outlined under the pointer, in the accent while focused, in the error colour while invalid. */
@Composable
private fun FieldFrame(
    look: FieldLook,
    interaction: MutableInteractionSource,
    empty: Boolean,
    inner: @Composable () -> Unit,
    onTextPlaced: (LayoutCoordinates) -> Unit = {},
    onRoom: (Int) -> Unit = {},
) {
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
        Modifier.background(FieldFill, MaterialTheme.shapes.small)
            .border(1.dp, outline, MaterialTheme.shapes.small)
            .heightIn(min = FIELD_HEIGHT)
            .padding(horizontal = FIELD_INSET, vertical = 4.dp),
        horizontalArrangement = if (look.atEnd) Arrangement.End else Arrangement.Start,
        verticalAlignment = if (look.lines) Alignment.Top else Alignment.CenterVertically,
    ) {
        val text: @Composable () -> Unit = {
            if (empty && look.placeholder != null) Text(look.placeholder, style = look.style().copy(color = colors.onSurfaceVariant))
            inner()
        }
        // A value stands at the box's end, in all the room the box leaves it, which is what it is fitted to.
        if (look.atEnd) {
            Box(
                Modifier.weight(1f).widthIn(min = look.endWidth).onSizeChanged {
                    onRoom(it.width)
                },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(Modifier.onGloballyPositioned(onTextPlaced)) { text() }
            }
        } else {
            Box(Modifier.weight(1f).onGloballyPositioned(onTextPlaced)) { text() }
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
internal data class ParameterLinks(val names: Set<String>, val colour: Color, val lit: IntRange? = null) : VisualTransformation {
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

internal val NAME = Regex("""[A-Za-z_][A-Za-z0-9_]*""")

// Every field is this tall at least, with its text this far in from its sides.
internal val FIELD_HEIGHT = 30.dp

/** The room above and below each row of an inspector: a field's, a choice's, a switch's. */
internal val ROW_GAP = 3.dp
internal val FIELD_INSET = 8.dp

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
    actionWidth: Dp = 0.dp,
    takesUnchanged: Boolean = false,
    name: (@Composable (Modifier) -> Unit)? = null,
    placeholder: String? = null,
    onEntered: () -> Unit = {},
    slider: InBoxSlider? = null,
) {
    val edit = rememberValueEdit(definition, degreeSigned(definition), check, onCommit, takesUnchanged)
    edit.onEntered = onEntered
    val result = edit.result
    val goTo = LocalGoToParameter.current
    // Opened for what was just made: it takes the keyboard, its value selected; let go, nothing just made is open.
    val opening = LocalOpening.current?.takeIf { it.label == label }
    val focus = remember { FocusRequester() }
    var opened by remember { mutableStateOf(false) }
    if (opening != null) LaunchedEffect(opening) { focus.requestFocus() }
    // Open as its tool was made, one Escape takes the tool back, as the same value on the model does.
    edit.escaped = { if (opened) opening?.escaped?.invoke() }
    LaunchedEffect(edit.focused) {
        if (edit.focused && opening != null) opened = true
        if (!edit.focused && opened) {
            opened = false
            opening?.close()
        }
    }
    Column(modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        val evaluated = (result as? FieldCheck.Valid)?.shown?.let { "= $it" }
        ValueRow(
            // What stands for the label where it is more than words, as a parameter's name is, with its menu.
            { place -> name?.invoke(place) ?: RowLabel(label, place) },
        ) { place ->
            ValueBox(
                edit,
                place.focusRequester(focus).testTag("$NUMBER_FIELD:$label"),
                FieldLook(
                    invalid = result is FieldCheck.Invalid,
                    trailing = evaluated,
                    placeholder = placeholder,
                    end = action,
                    endWidth = actionWidth,
                    slider = slider,
                ),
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
        val value = edit.value
        val selected = value.selection.takeIf { edit.focused && !it.collapsed }?.let { value.text.substring(it.min, it.max).trim() }
        if (selected != null && selected in LocalParameterNames.current) GoTo(selected) { goTo(selected) }
    }
}

/**
 * What focusing a value selects in [text]: all of it but its unit, as "18" of "18 mm", "60" of "60%" and "e1e2ea" of
 * "#e1e2ea", so what is typed replaces the value and the unit stays.
 */
internal fun valueRange(text: String): TextRange {
    val start = if (text.startsWith(LEADING_UNIT)) LEADING_UNIT.length else 0
    val end = TRAILING_UNIT.matchEntire(text)?.groups?.get(1)?.range?.let { it.last + 1 } ?: text.length
    return TextRange(start, end.coerceAtLeast(start))
}

// A value with a unit after a space, or a percent sign after it, the value first.
private val TRAILING_UNIT = Regex("""(.*\S)(?:\s+[A-Za-z°µ]+|\s*%)""")

// A colour's code stands after its hash, as a value after its unit.
private const val LEADING_UNIT = "#"

/** A small button above the end of the field that goes to parameter [name]; it never takes the keyboard. */
@Composable
private fun GoTo(name: String, go: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Popup(alignment = Alignment.TopEnd, offset = IntOffset(0, GO_LIFT), properties = PopupProperties(focusable = false)) {
            Surface(
                Modifier.outerShadow(4.dp, MaterialTheme.shapes.small),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primary,
            ) {
                Text(
                    "Go to $name",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).pointerTarget().clickable(onClick = go).testTag(GO_TO)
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
                dimension != null && value.dimension != dimension -> FieldCheck.Invalid(
                    Language.spoken.thisIsIsWanted2(value.dimension, dimension),
                )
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
        FieldLabel(label)
        // Each option keeps its whole name on one line: options share the row, and wrap onto the next when their names
        // will not fit side by side, never clipped (regression case 646).
        SharedRows(Modifier.weight(1f).border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)) {
            options.forEach { option ->
                val drawn = icon?.invoke(option)
                val pill = @Composable { modifier: Modifier ->
                    Surface(
                        onClick = { if (option != chosen) onChoose(option) },
                        color = if (option == chosen) colors.secondaryContainer else colors.surfaceContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = modifier.height(CHOICE_HEIGHT).pointerTarget(),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            val tint = if (option == chosen) colors.onSecondaryContainer else colors.onSurfaceVariant
                            if (drawn == null) {
                                Text(
                                    name(option),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = tint,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = CHOICE_PADDING),
                                )
                            } else {
                                Icon(drawn, name(option), Modifier.size(CHOICE_ICON), tint = tint)
                            }
                        }
                    }
                }
                // An option drawn as its icon says its name anywhere on it under the pointer, as a panel button does.
                if (drawn == null) {
                    pill(Modifier)
                } else {
                    HoverTooltip(tooltip = { Tip(name(option)) }) { pill(Modifier.fillMaxWidth()) }
                }
            }
        }
    }
}

/**
 * [content] laid out in rows as wide as given: each piece at least as wide as it needs, as many to a row as fit, and
 * each row's room left over shared out between its pieces.
 */
@Composable
private fun SharedRows(modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { pieces, given ->
    val room = if (given.hasBoundedWidth) given.maxWidth else Int.MAX_VALUE
    val needs = pieces.map { minOf(it.maxIntrinsicWidth(given.maxHeight), room) }
    val rows = mutableListOf(mutableListOf<Int>())
    var used = 0
    needs.forEachIndexed { at, need ->
        if (rows.last().isNotEmpty() && used + need > room) {
            rows += mutableListOf<Int>()
            used = 0
        }
        rows.last() += at
        used += need
    }
    val width = if (given.hasBoundedWidth) room else rows.maxOf { row -> row.sumOf { needs[it] } }
    val placed = rows.map { row ->
        // As one width each where the widest fits that many times, as a row of like choices reads best.
        val even = row.size * row.maxOf { needs[it] } <= width
        val spare = width - if (even) 0 else row.sumOf { needs[it] }
        row.mapIndexed { place, at ->
            val share = spare / row.size + if (place < spare % row.size) 1 else 0
            pieces[at].measure(Constraints.fixedWidth((if (even) 0 else needs[at]) + share))
        }
    }
    layout(width, placed.sumOf { row -> row.maxOfOrNull { it.height } ?: 0 }) {
        var y = 0
        placed.forEach { row ->
            var x = 0
            row.forEach { piece ->
                piece.place(x, y)
                x += piece.width
            }
            y += row.maxOfOrNull { it.height } ?: 0
        }
    }
}

/** The widest a value's box goes: past that, what is typed scrolls in it. */
val VALUE_MOST = 200.dp

/** The narrowest a value's box goes, room for a usual value and its unit, as "100.5 mm" or "-45°" (owner, 2026-11-24). */
val VALUE_LEAST = 72.dp

// As tall as a field, so a row of choices and a row with a field take the same room down a panel (regression case 472).
internal val CHOICE_HEIGHT = FIELD_HEIGHT
private val CHOICE_ICON = 18.dp
private val CHOICE_PADDING = 8.dp
