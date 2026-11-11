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

    internal fun open(close: () -> Unit) = closers.add(close)

    internal fun gone(close: () -> Unit) = closers.remove(close)

    /** Closes the newest popup; false where none is open. */
    fun closeNewest(): Boolean = closers.lastOrNull()?.let { it() } != null
}

/** The window's popups, given by the app's root. */
val LocalPopups = staticCompositionLocalOf { OpenPopups() }

/** Marks the popup this is called in as open while it is composed, for Escape to [close]. */
@Composable
fun ClosesOnEscape(close: () -> Unit) {
    val popups = LocalPopups.current
    val latest by rememberUpdatedState(close)
    DisposableEffect(popups) {
        val closer = { latest() }
        popups.open(closer)
        onDispose { popups.gone(closer) }
    }
}
