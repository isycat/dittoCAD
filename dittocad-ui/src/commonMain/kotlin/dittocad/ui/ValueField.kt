package dittocad.ui

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer

/**
 * The field a value is typed in, holding [typed]: a value set there from elsewhere, as each step of an edit sets it, is
 * laid out and drawn again and composes nothing. It is drawn in the one style every value has, its units and [links]
 * styled, in the room its box leaves it, never cut away ([fitValue]). [input] sees what the user does to it first;
 * [onTextLayout] is given what reads the text as laid out, and [onTextPlaced] where it stands.
 */
@Composable
internal fun ValueField(
    typed: TextFieldState,
    modifier: Modifier,
    look: FieldLook,
    links: VisualTransformation = VisualTransformation.None,
    input: InputTransformation? = null,
    onTextLayout: (() -> TextLayoutResult?) -> Unit = {},
    onTextPlaced: (LayoutCoordinates) -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val typing by interaction.collectIsFocusedAsState()
    val style = look.style()
    val places = Units.decimals
    val measurer = rememberTextMeasurer()
    val drawn = remember(typed, measurer) { DrawnValue(typed, measurer, ValueLook(style, places, typing, links)) }
    val now = ValueLook(style, places, typing, links)
    SideEffect { drawn.look = now }
    val empty by remember(typed) { derivedStateOf { typed.text.isEmpty() } }
    // The value selected whole, as focusing the box leaves it, shows no caret: none blinks unseen, waking the window at rest.
    val selected by remember(typed) { derivedStateOf { typed.selection.let { !it.collapsed && it == valueRange(typed.text.toString()) } } }
    BasicTextField(
        typed,
        inputTransformation = input,
        textStyle = style,
        cursorBrush = SolidColor(if (selected) Color.Unspecified else MaterialTheme.colorScheme.primary),
        lineLimits = TextFieldLineLimits.SingleLine,
        interactionSource = interaction,
        outputTransformation = drawn,
        onTextLayout = { onTextLayout(it) },
        modifier = modifier.hoverable(interaction).typingField(),
        decorator = TextFieldDecorator { inner -> FieldFrame(look, interaction, empty, inner, onTextPlaced) { drawn.room = it } },
    )
}

/** How a value's text is drawn: its [style], the document's [places], whether it is being typed in, and its [links]. */
private data class ValueLook(val style: TextStyle, val places: Int, val typing: Boolean, val links: VisualTransformation)

/** Draws what [typed] holds as [look] says, shortened to [room] while it is not typed in: read as the text is laid out. */
@Stable
private class DrawnValue(private val typed: TextFieldState, private val measurer: TextMeasurer, look: ValueLook) : OutputTransformation {
    var look by mutableStateOf(look)
    var room by mutableIntStateOf(0)

    // The room is read where the shortening is worked out alone: the box resized draws its text anew only where what it
    // shows changes.
    private val shortened by derivedStateOf {
        this.look.let { if (it.typing) null else fitValue(typed.text.toString(), it.style, room, measurer, it.places) }
    }

    override fun TextFieldBuffer.transformOutput() {
        val text = AnnotatedString(asCharSequence().toString())
        show(UnitStyling(shortened?.let(::ShownShort) ?: look.links).filter(text).text)
    }
}

/** Writes [drawn] in place of what this holds: letter for letter where it is as long, so the caret keeps its place. */
private fun TextFieldBuffer.show(drawn: AnnotatedString) {
    if (length == drawn.length) {
        drawn.indices.forEach { at -> if (charAt(at) != drawn[at]) replace(at, at + 1, drawn[at].toString()) }
    } else {
        replace(0, length, drawn.text)
    }
    drawn.spanStyles.forEach { addStyle(it.item, it.start, it.end) }
}
