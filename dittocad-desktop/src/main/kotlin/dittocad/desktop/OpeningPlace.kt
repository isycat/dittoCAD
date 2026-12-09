package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import java.awt.EventQueue
import java.awt.Window
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

/**
 * Whether [window]'s interface may be laid out: at once where [state] opens it restored; where it opens maximised, once
 * the window has opened and the events queued by then, its maximised resize among them, are handled. Until then the
 * window shows its own background alone, never the interface at its size before it is maximised.
 */
@Composable
internal fun rememberAtOpeningPlace(window: Window, state: WindowState): Boolean =
    rememberAtOpeningPlace(state, window.isShowing) { opened ->
        val opening = object : WindowAdapter() {
            override fun windowOpened(event: WindowEvent) = opened()
        }
        window.addWindowListener(opening)
        AutoCloseable { window.removeWindowListener(opening) }
    }

/** As the window's own: [showing] whether the window shows already; else [listen] hears it open, until what it gives is closed. */
@Composable
internal fun rememberAtOpeningPlace(state: WindowState, showing: Boolean, listen: (opened: () -> Unit) -> AutoCloseable): Boolean {
    var placed by remember { mutableStateOf(state.placement != WindowPlacement.Maximized) }
    if (!placed) {
        DisposableEffect(Unit) {
            val settle = { EventQueue.invokeLater { placed = true } }
            if (showing) {
                settle()
                onDispose { }
            } else {
                val listening = listen(settle)
                onDispose { listening.close() }
            }
        }
    }
    return placed
}
