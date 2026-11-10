package dittocad.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * The one rule every value field keeps with its keys (owner report 240): Enter takes what is typed, through [take], told
 * whether Ctrl was held; Escape puts the value back, through [putBack], and leaves the field for [home]. Nothing around
 * a field handles these keys before it, so no field is left without them.
 */
fun Modifier.valueKeys(home: FocusRequester?, take: (ctrl: Boolean) -> Unit, putBack: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val down = event.type == KeyEventType.KeyDown
    when {
        down && (event.key == Key.Enter || event.key == Key.NumPadEnter) -> true.also { take(event.isCtrlPressed) }
        down && event.key == Key.Escape -> true.also {
            putBack()
            home?.requestFocus()
        }
        else -> false
    }
}
