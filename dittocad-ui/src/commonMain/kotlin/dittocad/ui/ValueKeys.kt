package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch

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

/**
 * Hears [entered] as the keyboard comes to this field and [left] once it has gone: a field at rest hands the keyboard on
 * to its text as it is entered, which is no leaving.
 */
@Composable
internal fun keyboardIn(entered: () -> Unit, left: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val enters by rememberUpdatedState(entered)
    val leaves by rememberUpdatedState(left)
    val held = remember { booleanArrayOf(false) }
    val within = remember { booleanArrayOf(false) }
    // Taken away with the keyboard in it, a field is left as well.
    DisposableEffect(Unit) { onDispose { if (within[0]) leaves() } }
    return Modifier.onFocusChanged { state ->
        held[0] = state.hasFocus
        if (state.hasFocus && !within[0]) {
            within[0] = true
            enters()
        } else if (!state.hasFocus && within[0]) {
            scope.launch {
                withFrameNanos {}
                if (!held[0] && within[0]) {
                    within[0] = false
                    leaves()
                }
            }
        }
    }
}

/**
 * What Enter does in every shared number field once what is typed is kept: it confirms the tool open (regression case 611)
 * and gives the keyboard back to the window. What is refused stays to be put right, and never comes here.
 */
@Composable
internal fun entersAsValues(): () -> Boolean {
    val confirm = LocalConfirmTool.current
    val home = LocalHome.current
    return {
        confirm?.invoke()
        home?.requestFocus()
        // Without a window to go back to, the field gives the keyboard away by itself.
        home != null || confirm != null
    }
}

/** Whether a name edited where it stands was last left by a key of its own, not by a click elsewhere. */
internal class NameKeys {
    var left = false
}

/**
 * What a name edited where it stands does with its keys besides its own: [keys] notes that one of them, Enter, Tab or
 * Escape, ends it, so the keyboard can go back to the window; the keys bound to Undo and Redo leave it first and then
 * undo or redo the model.
 */
internal fun Modifier.endsAsNames(keys: NameKeys): Modifier = composed {
    onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown) keys.left = event.entersValue || event.key == Key.Tab || event.key == Key.Escape
        false
    }.leavesForHistory()
}

/** Leaves the field on the keys bound to Undo and Redo, which then undo or redo the model (report 576). */
internal fun Modifier.leavesForHistory(): Modifier = composed {
    val history = LocalHistoryKeys.current
    val home = LocalHome.current
    onPreviewKeyEvent { event ->
        val runs = keysOf(event)?.takeIf { event.type == KeyEventType.KeyDown && history?.takes(it) == true }
        if (runs != null) {
            home?.requestFocus()
            history?.runs(runs)
        }
        runs != null
    }
}

private val KeyEvent.entersValue: Boolean get() = key == Key.Enter || key == Key.NumPadEnter
