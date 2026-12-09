package dittocad.render

/**
 * Counts what has happened that a check of a real window may wait on: here each frame presented or failed on a
 * window's surface, and, where a check counts them, each event its window's thread has run. A check waits for the
 * count to move, then looks again at what it waits for: it waits on what happens, never for a time.
 */
object Happenings {
    private val lock = Object()

    /** How many things have happened. Guarded by [lock]. */
    private var happened = 0L

    /** How many things have happened so far. */
    val count: Long get() = synchronized(lock) { happened }

    /** Something happened. */
    fun happened() {
        synchronized(lock) {
            happened++
            lock.notifyAll()
        }
    }

    /** Waits until something has happened since the count was [seen]; the count then. */
    fun awaitAfter(seen: Long): Long = synchronized(lock) {
        while (happened == seen) lock.wait()
        happened
    }
}
