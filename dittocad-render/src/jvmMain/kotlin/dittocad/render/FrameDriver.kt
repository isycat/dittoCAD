package dittocad.render

/**
 * Presents what the window shows, off the window's thread: one frame for each state that differs from the one before
 * it, none for a state shown again. States given while a frame is being presented wait, and only the last of them is
 * presented, so the presenter is never behind by more than the frame it is making, however fast states arrive.
 *
 * - [worker] runs a task on the thread frames are presented on;
 * - [same] says whether two states draw the same;
 * - [present] draws and presents a state on that thread, and says whether it could (false: nothing to present on yet).
 *   Where it throws, that state counts as not presented and is tried again when it is shown again; what it threw is
 *   the worker's to report.
 */
class FrameDriver<T : Any>(
    private val worker: (Runnable) -> Unit,
    private val same: (T, T) -> Boolean,
    private val present: (T) -> Boolean,
) {
    /** The state asked for last: presented, being presented or waiting. Guarded by this. */
    private var latest: T? = null

    /** The state to present next, where it is not yet taken. Guarded by this. */
    private var waiting: T? = null

    /** Whether [latest] could not be presented when it was tried: there was nothing to present on yet. Guarded by this. */
    private var unpresented = false

    /** Whether the worker has a drain to run or running. Guarded by this. */
    private var draining = false

    /** How many frames have been presented since this was made. */
    var presents = 0
        private set

    /** How many frames failed as they were presented since this was made. */
    var failures = 0
        private set

    /** Whether a frame is being presented or due on the worker: a drain queued or running. */
    val presenting: Boolean get() = synchronized(this) { draining }

    /** Where the driver stands, for a check that waited on it in vain: what waits, and whether a frame is being presented. */
    val standing: String
        get() = synchronized(this) {
            "presented $presents of $changes changes, $failures failed; " +
                (if (draining) "a frame being presented or due" else "none being presented") +
                (if (waiting != null) ", a state waiting" else "") +
                (if (unpresented) ", the latest not presented" else "")
        }

    /** [state] failed as it was presented: it counts as not presented, and the states waiting are taken up again. */
    private fun failed(state: T) {
        val more = synchronized(this) {
            failures++
            if (latest === state) unpresented = true
            (waiting != null).also { draining = it }
        }
        Happenings.happened()
        if (more) worker(::drain)
    }

    /** How long before the state shown last the one before it was given, in nanoseconds: how often the window has news. */
    @Volatile
    var changeInterval = 0L
        private set
    private var lastChange = 0L

    /**
     * Since when, by System.nanoTime, a state has waited to be taken up to be presented; 0 while none waits: what the
     * stall watch looks at to see what held the frames' thread while a state waited.
     */
    @Volatile
    var waitingSince = 0L
        private set

    /** How many states differing from the one before them have been given since this was made. */
    var changes = 0
        private set

    /**
     * Shows [state]: presents it, unless it draws the same as the state shown last and that one was presented. A state
     * that could not be presented yet is kept, and presented when it is shown again or [again] is called.
     */
    fun show(state: T) {
        synchronized(this) {
            val shown = latest?.let { same(it, state) } == true
            if (shown && !unpresented) return
            if (!shown) {
                changes++
                val now = System.nanoTime()
                changeInterval = now - lastChange
                lastChange = now
            }
            latest = state
            if (waiting == null) waitingSince = System.nanoTime()
            waiting = state
            if (draining) return
            draining = true
        }
        worker(::drain)
    }

    /**
     * Presents the state shown last again: the surface lost what it showed, as when the window is uncovered, or has
     * only now come to be, where the state could not be presented before.
     */
    fun again() {
        synchronized(this) {
            if (waiting == null) waitingSince = System.nanoTime()
            waiting = latest ?: return
            if (draining) return
            draining = true
        }
        worker(::drain)
    }

    private fun drain() {
        while (true) {
            val state = synchronized(this) {
                waiting.also {
                    waiting = null
                    waitingSince = 0L
                } ?: run {
                    draining = false
                    return
                }
            }
            // A frame that fails is one frame lost, and never the end of all frames after it: what it threw goes on to
            // end this thread's task, as it did, but it used to leave the driver marked as draining for good, and no state
            // was presented again (report 398). The driver is left ready, and what waits is taken up by a new task.
            var done = false
            val presented = try {
                present(state).also { done = true }
            } finally {
                if (!done) failed(state)
            }
            synchronized(this) {
                if (presented) presents++
                // A newer state may be waiting already: what could not be presented matters only while it is the latest.
                if (latest === state) unpresented = !presented
            }
            Happenings.happened()
        }
    }
}
