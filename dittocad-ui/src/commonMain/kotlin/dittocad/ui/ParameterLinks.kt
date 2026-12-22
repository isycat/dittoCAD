package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.components.outerShadow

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

/** A parameter's name selected in [edit]'s value: a small Go beside the field takes the user to it. */
@Composable
internal fun GoToSelected(edit: ValueEdit) {
    val goTo = LocalGoToParameter.current
    val names = LocalParameterNames.current
    val selected by remember(edit, names) { derivedStateOf { edit.selectedText()?.takeIf { it in names } } }
    selected?.let { name -> GoTo(name) { goTo(name) } }
}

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
