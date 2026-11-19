package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos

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
