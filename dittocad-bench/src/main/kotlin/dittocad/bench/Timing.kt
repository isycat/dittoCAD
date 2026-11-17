package dittocad.bench

import dittocad.kernel.Tasks

/**
 * One timed operation: the median and the fastest of its runs, after warm-up runs the JIT compiles on; where it is
 * guarded from growing back, the [work] one run does, as its own objects count it, and the most it may do, [ceiling].
 * The times are reported, never judged: they depend on the machine and its load, and the work on neither.
 */
internal class Timing(val name: String, val runs: Int, val medianMillis: Double, val bestMillis: Double, val work: Counted? = null) {
    val over: Boolean get() = work != null && work.count > work.ceiling
}

/** Work that shares nothing, run side by side on the JVM's common pool, as the app runs it. */
internal object SideBySide : Tasks {
    override fun <T> all(work: List<() -> T>): List<T> = work.parallelStream().map { it() }.toList()
}

/** The [count] of [what] one run of an operation does, and the most it may do, [ceiling]. */
internal class Counted(val what: String, val count: Long, val ceiling: Long)

internal fun time(name: String, warmups: Int = 10, runs: Int = 30, work: Counted? = null, block: () -> Unit): Timing {
    repeat(warmups) { block() }
    val samples = List(runs) {
        val start = System.nanoTime()
        block()
        (System.nanoTime() - start) / NANOS_PER_MILLI
    }.sorted()
    return Timing(name, runs, samples[runs / 2], samples.first(), work)
}

/** One run of [block], timed: what the first use in a fresh process costs, before the JIT has compiled anything of it. */
internal fun once(name: String, block: () -> Unit): Timing {
    val start = System.nanoTime()
    block()
    val millis = (System.nanoTime() - start) / NANOS_PER_MILLI
    return Timing(name, 1, millis, millis)
}

private const val NANOS_PER_MILLI = 1e6
