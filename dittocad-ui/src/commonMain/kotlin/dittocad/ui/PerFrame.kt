package dittocad.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput

/**
 * What the pointer asks for, done once a frame, the latest asked for winning: so a mouse that reports four thousand
 * times a second costs no more than one that reports sixty (owner, 2026-11-12 and 2026-11-19). An event only keeps the
 * work it asks for; [FlushEachFrame] does it in the next frame, before that frame is drawn, so it is never late and
 * never done twice in a frame. Work that adds up, as a drag's steps do, keeps what it adds up itself and reads it there.
 */
class PerFrame {
    private var pending: (() -> Unit)? = null

    /** Counts each time work is kept with none kept before it: what [FlushEachFrame] waits on, once a frame at most. */
    internal var kept by mutableIntStateOf(0)
        private set

    /** How many times work was done: what a burst of events is counted by. */
    var done = 0
        private set

    /** Keeps [work] for the next frame, in place of any kept before it. */
    fun offer(work: () -> Unit) {
        if (pending == null) kept++
        pending = work
    }

    /** Does the work kept, if any: in the frame it was kept for, or as the pointer lets go. */
    fun flush() {
        val work = pending ?: return
        pending = null
        done++
        work()
    }

    /** Forgets the work kept, as when what it was for has ended. */
    fun drop() {
        pending = null
    }
}

/** Does [perFrame]'s kept work in the next frame after it was kept, before that frame is drawn. */
@Composable
fun FlushEachFrame(perFrame: PerFrame) {
    LaunchedEffect(perFrame) {
        snapshotFlow { perFrame.kept }.collect {
            withFrameNanos { perFrame.flush() }
        }
    }
}

/**
 * A drag of what this modifies followed once a frame, whatever the pointer's rate: [started] as it starts, [dragged] with
 * how far it has gone since in the frame's last event, at most once a frame, and [ended] once the last step is done.
 * The one way a piece of the interface follows a drag (docs/ux-standards.md, the pointer's rate): its events never
 * reach [dragged] one by one.
 */
@Composable
fun Modifier.dragEachFrame(key: Any?, started: () -> Unit, dragged: (Offset) -> Unit, ended: () -> Unit): Modifier {
    val perFrame = remember { PerFrame() }
    FlushEachFrame(perFrame)
    val start by rememberUpdatedState(started)
    val step by rememberUpdatedState(dragged)
    val end by rememberUpdatedState(ended)
    return pointerInput(key) {
        var gone = Offset.Zero
        val over = {
            perFrame.flush()
            end()
        }
        detectDragGestures(
            onDragStart = {
                gone = Offset.Zero
                start()
            },
            onDragEnd = over,
            onDragCancel = over,
        ) { change, by ->
            change.consume()
            gone += by
            val now = gone
            perFrame.offer { step(now) }
        }
    }
}
