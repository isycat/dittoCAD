package dittocad.bench

/** One timed operation: the median and the fastest of its runs, after warm-up runs the JIT compiles on. */
internal class Timing(val name: String, val runs: Int, val medianMillis: Double, val bestMillis: Double)

internal fun time(name: String, warmups: Int = 10, runs: Int = 30, block: () -> Unit): Timing {
    repeat(warmups) { block() }
    val samples = List(runs) {
        val start = System.nanoTime()
        block()
        (System.nanoTime() - start) / NANOS_PER_MILLI
    }.sorted()
    return Timing(name, runs, samples[runs / 2], samples.first())
}

/** One run of [block], timed: what the first use in a fresh process costs, before the JIT has compiled anything of it. */
internal fun once(name: String, block: () -> Unit): Timing {
    val start = System.nanoTime()
    block()
    val millis = (System.nanoTime() - start) / NANOS_PER_MILLI
    return Timing(name, 1, millis, millis)
}

private const val NANOS_PER_MILLI = 1e6
