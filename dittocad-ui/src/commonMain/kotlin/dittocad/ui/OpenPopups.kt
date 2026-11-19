package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The menus, palettes and questions open over the window, newest last, so Escape closes the newest wherever the
 * keyboard is, inside it or not (report 328).
 */
class OpenPopups {
    private val closers = mutableStateListOf<() -> Unit>()
    private val takers = mutableMapOf<() -> Unit, (String) -> Boolean>()

    internal fun open(close: () -> Unit, keys: ((String) -> Boolean)? = null) {
        closers.add(close)
        keys?.let { takers[close] = it }
    }

    internal fun gone(close: () -> Unit) {
        closers.remove(close)
        takers.remove(close)
    }

    /** How many are open now. */
    val open: Int get() = closers.size

    /** Closes the newest popup; false where none is open. */
    fun closeNewest(): Boolean = closers.lastOrNull()?.let { it() } != null

    /** Hands [keys] to the newest popup, where it takes keys, as a menu takes its rows' letters; whether it took them. */
    fun keys(keys: String): Boolean = closers.lastOrNull()?.let(takers::get)?.invoke(keys) == true
}

/** The window's popups, given by the app's root. */
val LocalPopups = staticCompositionLocalOf { OpenPopups() }

/** Marks the popup this is called in as open while it is composed, for Escape to [close]. */
@Composable
fun ClosesOnEscape(close: () -> Unit) = ClosesOnEscape(close, null)

/** As [ClosesOnEscape], with [keys] given the keys pressed while this popup is the newest open; true where it took them. */
@Composable
fun ClosesOnEscape(close: () -> Unit, keys: ((String) -> Boolean)?) {
    val popups = LocalPopups.current
    val latest by rememberUpdatedState(close)
    val latestKeys by rememberUpdatedState(keys)
    DisposableEffect(popups) {
        val closer = { latest() }
        popups.open(closer) { pressed -> latestKeys?.invoke(pressed) == true }
        onDispose { popups.gone(closer) }
    }
}
