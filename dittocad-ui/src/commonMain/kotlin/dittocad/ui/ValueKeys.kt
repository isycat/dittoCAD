package dittocad.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * Confirms the tool open, where one is, as its Apply does: what Enter in a value field does once it has taken the value
 * (report 611).
 */
val LocalConfirmTool = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * The one rule every value field keeps with its keys (regression case 240): Enter takes what is typed, through [take], told
 * whether Ctrl was held, and leaves the field for [home]; Escape puts the value back, through [putBack], leaves the field for [home], and does what
 * else [escaped] does, as take back the tool the field opened with. The keys bound
 * to Undo and Redo leave the field as Escape does and undo or redo the model (report 576); where what was typed was
 * already shown on the model, [takenBack] takes it back as that step instead. Nothing around a field handles these keys
 * before it, so no field is left without them.
 */
fun Modifier.valueKeys(
    home: FocusRequester?,
    take: (ctrl: Boolean) -> Unit,
    putBack: () -> Unit,
    takenBack: () -> Boolean = { false },
    escaped: () -> Unit = {},
    refused: () -> Boolean = { false },
): Modifier = composed {
    val history = LocalHistoryKeys.current
    val confirm = LocalConfirmTool.current
    // Whether the field, or what is in it, has the keyboard.
    val holding = remember { booleanArrayOf(false) }
    onFocusChanged { holding[0] = it.hasFocus }.onPreviewKeyEvent { event ->
        val down = event.type == KeyEventType.KeyDown
        val keys = keysOf(event)?.takeIf { down && history?.takes(it) == true }
        when {
            // Enter takes the value, changed or not, and confirms the tool open, which ends (regression case 611); then the
            // keyboard goes back to the viewport, unless taking it sent the keyboard elsewhere or [refused] what is
            // typed, which stays to be put right (owner, 2026-12-02: a field kept the keyboard after Enter).
            down && (event.key == Key.Enter || event.key == Key.NumPadEnter) -> true.also {
                take(event.isCtrlPressed)
                confirm?.invoke()
                if (holding[0] && !refused()) home?.requestFocus()
            }
            down && event.key == Key.Escape -> true.also {
                putBack()
                home?.requestFocus()
                escaped()
            }
            keys != null -> true.also {
                val shown = takenBack()
                if (!shown) putBack()
                home?.requestFocus()
                if (!shown) history?.runs(keys)
            }
            else -> false
        }
    }
}
