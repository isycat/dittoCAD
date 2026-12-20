package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/** Which text field has the keyboard, and where it is in the window, for a press elsewhere to take the keyboard from it. */
class TypingPlace {
    internal var owner: Any? = null
    internal var at: (() -> Rect?)? = null

    /** Whether [point], in the window, is off the field that has the keyboard; false where no field has it. */
    internal fun off(point: Offset): Boolean = at?.invoke()?.contains(point) == false
}

/** Where the text field that has the keyboard is, for the window. */
val LocalTypingPlace = staticCompositionLocalOf { TypingPlace() }

/**
 * Marks a text field, every one: while it has the keyboard, [focused] by default, the window hears so ([LocalTyping]) and
 * knows where it is ([LocalTypingPlace]), so a press anywhere else confirms it as Enter would (regression case 279).
 */
@Composable
fun Modifier.typingField(focused: (FocusState) -> Boolean = { it.isFocused }): Modifier {
    val typing = LocalTyping.current
    val place = LocalTypingPlace.current
    val owner = remember { Any() }
    // Where the field was laid out last, measured as it was laid out: a press never measures a node, which may by then
    // be on its way out of the layout (measuring one then broke the window: LayoutNode not found in RectList).
    val laid = remember { arrayOfNulls<Rect>(1) }
    fun release() {
        if (place.owner !== owner) return
        place.owner = null
        place.at = null
    }
    DisposableEffect(place) { onDispose(::release) }
    return onGloballyPositioned { laid[0] = it.boundsInWindow() }.onFocusChanged { state ->
        val has = focused(state)
        typing(has)
        if (has) {
            place.owner = owner
            place.at = { laid[0] }
        } else {
            release()
        }
    }
}
