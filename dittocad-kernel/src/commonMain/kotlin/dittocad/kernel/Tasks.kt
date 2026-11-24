package dittocad.kernel

/**
 * How pieces of work that share nothing are run: one after another, or side by side where the platform has threads.
 * Each piece's result comes back in the order the pieces were given, however they ran.
 */
interface Tasks {
    fun <T> all(work: List<() -> T>): List<T>

    /** Whether the pieces run side by side: work done only so that it can be shared out is not done where they do not. */
    val sideBySide: Boolean get() = true

    /** How many pieces it runs side by side at most: work shared out among more pieces waits for one of them. */
    val width: Int get() = 1

    companion object {
        /** One after another, as on a platform without threads. */
        val ONE_BY_ONE: Tasks = object : Tasks {
            override val sideBySide: Boolean get() = false

            override fun <T> all(work: List<() -> T>): List<T> = work.map { it() }
        }
    }
}
