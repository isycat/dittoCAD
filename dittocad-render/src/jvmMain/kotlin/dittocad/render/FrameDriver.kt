package dittocad.render

/**
 * Presents what the window shows, off the window's thread: one frame for each state that differs from the one before
 * it, none for a state shown again. States given while a frame is being presented wait, and only the last of them is
 * presented, so the presenter is never behind by more than the frame it is making, however fast states arrive.
 *
 * - [worker] runs a task on the thread frames are presented on;
 * - [same] says whether two states draw the same;
 * - [present] draws and presents a state on that thread, and says whether it could (false: nothing to present on yet).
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
            if (!shown) changes++
            latest = state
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
            waiting = latest ?: return
            if (draining) return
            draining = true
        }
        worker(::drain)
    }

    private fun drain() {
        while (true) {
            val state = synchronized(this) {
                waiting.also { waiting = null } ?: run {
                    draining = false
                    return
                }
            }
            val presented = present(state)
            synchronized(this) {
                if (presented) presents++
                // A newer state may be waiting already: what could not be presented matters only while it is the latest.
                if (latest === state) unpresented = !presented
            }
        }
    }
}
