package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The menus, palettes and questions open over the window, newest last, so Escape closes the newest wherever the
 * keyboard is, inside it or not (report 328).
 *
 * A dialog or the file picker is modal ([modal]): while one is open, every key and the mouse's back and forward buttons
 * go to it, or to a menu opened over it, and nowhere else. The keymap, a tool's keys and holds, a question's letters and
 * the window's own back and forward run nothing until it closes (owner, 2026-12-02: no keybinding leaks past a dialog).
 */
class OpenPopups {
    private class Open(val close: () -> Unit, val keys: ((String) -> Boolean)?, val modal: Boolean, val steps: ((Boolean) -> Unit)?)

    private val opened = mutableStateListOf<Open>()

    internal fun open(close: () -> Unit, keys: ((String) -> Boolean)? = null, modal: Boolean = false, steps: ((Boolean) -> Unit)? = null) {
        opened.add(Open(close, keys, modal, steps))
    }

    internal fun gone(close: () -> Unit) {
        val wasModal = modal
        opened.removeAll { it.close === close }
        if (wasModal && !modal) modalGone?.invoke()
    }

    /**
     * Told as the last modal goes, in the frame it does: a document of the host's, which the dialog stood beside and not
     * in, takes the keyboard back by it before another key is pressed.
     */
    internal var modalGone: (() -> Unit)? = null

    /** Whether something in a dialog over the window has the keyboard. */
    internal var keysInDialog: Boolean by mutableStateOf(false)

    /** How many are open now. */
    val open: Int get() = opened.size

    /** Whether a modal dialog or the file picker is open: then keys reach nothing behind it. */
    val modal: Boolean get() = opened.any { it.modal }

    /** Closes the newest popup; false where none is open. */
    fun closeNewest(): Boolean = opened.lastOrNull()?.let { it.close() } != null

    /** Hands [keys] to the newest popup, where it takes keys, as a menu takes its rows' letters; whether it took them. */
    fun keys(keys: String): Boolean = opened.lastOrNull()?.keys?.invoke(keys) == true

    /**
     * The mouse's back ([back]) or forward button, pressed while a modal is open: the newest modal that steps through
     * where it has been, as the file picker does, steps; whether one did.
     */
    fun step(back: Boolean): Boolean = opened.lastOrNull { it.modal }?.steps?.let { it(back) } != null
}

/** The window's popups, given by the app's root. */
val LocalPopups = staticCompositionLocalOf { OpenPopups() }

/** Marks the popup this is called in as open while it is composed, for Escape to [close]. */
@Composable
fun ClosesOnEscape(close: () -> Unit) = ClosesOnEscape(close, null)

/** As [ClosesOnEscape], with [keys] given the keys pressed while this popup is the newest open; true where it took them. */
@Composable
fun ClosesOnEscape(close: () -> Unit, keys: ((String) -> Boolean)?) = Registered(close, keys, modal = false, steps = null)

/**
 * Marks the dialog or file picker this is called in as modal while it is composed ([OpenPopups.modal]): Escape [close]s
 * it, [keys] takes the keys pressed while it is the newest open, and [steps] the mouse's back and forward buttons. A key
 * press [keys] says it took types nothing: the window drops its character, so a key a field is typed with is never taken.
 */
@Composable
fun ModalSurface(close: () -> Unit, keys: ((String) -> Boolean)? = null, steps: ((Boolean) -> Unit)? = null) =
    Registered(close, keys, modal = true, steps = steps)

@Composable
private fun Registered(close: () -> Unit, keys: ((String) -> Boolean)?, modal: Boolean, steps: ((Boolean) -> Unit)?) {
    val popups = LocalPopups.current
    val latest by rememberUpdatedState(close)
    val latestKeys by rememberUpdatedState(keys)
    val latestSteps by rememberUpdatedState(steps)
    val stepping = steps != null
    DisposableEffect(popups) {
        val closer = { latest() }
        val stepper = if (stepping) { back: Boolean -> latestSteps?.invoke(back) ?: Unit } else null
        popups.open(closer, { pressed -> latestKeys?.invoke(pressed) == true }, modal, stepper)
        onDispose { popups.gone(closer) }
    }
}
