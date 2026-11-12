package dittocad.ui

import dittocad.exchange.Tasks

/** Work that shares nothing, run side by side on the JVM's common pool, each result in the order the work was given. */
object ParallelTasks : Tasks {
    override fun <T> all(work: List<() -> T>): List<T> = work.parallelStream().map { it() }.toList()
}
