package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos

/**
 * What the pointer asks for, done at most once a frame of the pointer's own time, the latest asked for winning: so a
 * mouse that reports a thousand times a second costs no more than one that reports sixty (owner, 2026-11-12). Work
 * offered within a frame of the last done waits for the next frame, where [FlushEachFrame] does it, so where the
 * pointer comes to rest is where the work ends up.
 */
class PerFrame(private val frameMillis: Long = FRAME_MILLIS) {
    private var lastDone = Long.MIN_VALUE / 2
    private var pending: (() -> Unit)? = null

    /** Counts each time work is kept for later: what [FlushEachFrame] waits on. */
    internal var kept by mutableIntStateOf(0)
        private set

    /** How many times work was done: what a burst of events is counted by. */
    var done = 0
        private set

    /** Does [work] now, the pointer's time [at], if a frame has passed since work was last done; else keeps it for later. */
    fun offer(at: Long, work: () -> Unit) {
        if (at - lastDone >= frameMillis) {
            pending = null
            run(at, work)
        } else {
            pending = work
            kept++
        }
    }

    /** Does the work kept, if any, a frame after the last work done: where the pointer came to rest. */
    fun flushKept() = flush(lastDone + frameMillis)

    /** Does the work kept, if any, as at the pointer's time [at]: when it fell due, or as the pointer lets go. */
    fun flush(at: Long) {
        val work = pending ?: return
        pending = null
        run(at, work)
    }

    /** Forgets the work kept, as when what it was for has ended. */
    fun drop() {
        pending = null
    }

    private fun run(at: Long, work: () -> Unit) {
        lastDone = at
        done++
        work()
    }

    companion object {
        /** A frame, in milliseconds, at sixty a second. */
        const val FRAME_MILLIS = 16L
    }
}

/** Does [perFrame]'s kept work at the next frame after it was kept, so none waits for another pointer event. */
@Composable
fun FlushEachFrame(perFrame: PerFrame) {
    LaunchedEffect(perFrame) {
        snapshotFlow { perFrame.kept }.collect {
            withFrameNanos { }
            perFrame.flushKept()
        }
    }
}
