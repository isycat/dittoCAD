package dittocad.exchange

/**
 * How pieces of work that share nothing are run: one after another, or side by side where the platform has threads.
 * Each piece's result comes back in the order the pieces were given, however they ran.
 */
interface Tasks {
    fun <T> all(work: List<() -> T>): List<T>

    companion object {
        /** One after another, as on a platform without threads. */
        val ONE_BY_ONE: Tasks = object : Tasks {
            override fun <T> all(work: List<() -> T>): List<T> = work.map { it() }
        }
    }
}
