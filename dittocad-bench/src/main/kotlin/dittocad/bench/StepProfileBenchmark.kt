package dittocad.bench

import java.util.concurrent.Executors

/** The kernel's functions [stack] is in, the innermost first, each named once: a function's own lambdas count as it. */
private fun kernelCalls(stack: Array<StackTraceElement>): List<String> = stack.filter { it.className.startsWith(KERNEL) }
    .map { "${it.className.substringAfterLast('.').substringBefore('$')}.${it.methodName.substringBefore('$')}" }
    .distinct()

/** The [SHOWN] of [counts] that are the most, each as a share of [of], in a table headed [title]. */
private fun shares(title: String, counts: Map<String, Int>, of: Int): List<String> = listOf("", "| $title | Share |", "|---|---:|") +
    counts.entries.sortedByDescending { it.value }.take(SHOWN).map { "| ${it.key} | ${"%.1f".format(PERCENT * it.value / of)} % |" }

/**
 * What [report] says, and after it where the kernel was while it worked: every [EVERY_MILLIS] each thread that is in
 * the kernel is looked at, and the kernel's functions it is in are counted. A function's share is of all those looks,
 * whether it or one it called was working, so the shares say where the work goes however busy the machine is, and
 * sum to more than the whole. The innermost functions' shares, each look counted once, follow.
 */
internal fun profiled(report: () -> String): String {
    val working = Executors.newSingleThreadExecutor { runnable -> Thread(runnable).apply { isDaemon = true } }.submit(report)
    val looks = generateSequence {
        Thread.sleep(EVERY_MILLIS)
        Thread.getAllStackTraces().values.map(::kernelCalls).filter { it.isNotEmpty() }
    }.takeWhile { !working.isDone }.flatten().toList()
    val within = looks.flatten().groupingBy { it }.eachCount()
    val innermost = looks.groupingBy { it.first() }.eachCount()
    return (
        listOf(working.get(), "${looks.size} looks at threads in the kernel, one every $EVERY_MILLIS ms.") +
            shares("In the function or one it called", within, looks.size) +
            shares("In the function itself", innermost, looks.size)
        ).joinToString(System.lineSeparator(), postfix = System.lineSeparator())
}

private const val KERNEL = "dittocad.kernel."
private const val EVERY_MILLIS = 5L
private const val SHOWN = 60
private const val PERCENT = 100.0
