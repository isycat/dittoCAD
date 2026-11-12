package dittocad.ui

/**
 * What the pointer asks for, done at most once a frame of the pointer's own time, the latest asked for winning: so a
 * mouse that reports a thousand times a second costs no more than one that reports sixty. Work offered within a frame of the last done waits; the pointer loop
 * waits for its next event no longer than [dueIn] says, then does it with [flush], so where the pointer comes to rest
 * is where the work ends up.
 */
class PerFrame(private val frameMillis: Long = FRAME_MILLIS) {
    private var lastDone = Long.MIN_VALUE / 2
    private var pending: (() -> Unit)? = null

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
        }
    }

    /** How long after the pointer's time [now] the work kept is due, at least a millisecond; null where none is kept. */
    fun dueIn(now: Long): Long? = pending?.let { (lastDone + frameMillis - now).coerceAtLeast(1L) }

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
