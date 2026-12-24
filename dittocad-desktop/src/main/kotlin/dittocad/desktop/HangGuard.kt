package dittocad.desktop

import java.util.concurrent.TimeUnit

/** How long a check's run may go on before it counts as hung where its runner names no limit: the build's for a test. */
private const val HUNG_AFTER_MINUTES = 30L

/** The system property a check's runner names its own limit by, in seconds, as the deploy script does. */
private const val HUNG_AFTER_PROPERTY = "dittocad.hungAfterSeconds"

private const val MILLIS_IN_SECOND = 1000L

/**
 * The one guard against a check that never ends. A check waits for what happens, never for a time, so one that hangs
 * would wait for ever: after the seconds [HUNG_AFTER_PROPERTY] names, or [HUNG_AFTER_MINUTES], the guard says the check
 * hung and what it waited on, writes every thread's stack, and ends the process with 1. It never decides a pass: a
 * run that ends ends before it. The app has one too over its recovery ([Recovery]), its window already gone.
 */
internal object HangGuard {
    /** What the run waits on now, said where it hangs. */
    private val waiting = java.util.concurrent.atomic.AtomicReference<() -> String> { "nothing named" }

    /** Runs [block], which waits on what [describe] says, the hang guard told of it meanwhile. */
    fun <T> waitingFor(describe: () -> String, block: () -> T): T {
        val before = waiting.getAndSet(describe)
        try {
            return block()
        } finally {
            waiting.set(before)
        }
    }

    /**
     * Starts the guard over the run of [what], for the rest of the process, [hungAfter] in milliseconds, which it ends
     * by [end]: at once, waiting for nothing a hang may hold.
     */
    fun start(what: String, hungAfter: Long = limit(), end: () -> Unit = { Runtime.getRuntime().halt(1) }) {
        Thread({
            Thread.sleep(hungAfter)
            // Said before the stacks are asked for: they need every thread to stop, which one held by the system may not.
            System.err.println(
                "$what failed: hung, still running after ${hungAfter / MILLIS_IN_SECOND} s, waiting on ${waiting.get()()}. Every thread:",
            )
            val stacks = Thread.getAllStackTraces().entries.joinToString("\n\n") { (thread, frames) ->
                "\"${thread.name}\" ${thread.state}\n" + frames.joinToString("\n") { "    at $it" }
            }
            System.err.println(stacks)
            end()
        }, "hang guard").apply { isDaemon = true }.start()
    }

    private fun limit(): Long = System.getProperty(HUNG_AFTER_PROPERTY)?.toLongOrNull()?.let(TimeUnit.SECONDS::toMillis)
        ?: TimeUnit.MINUTES.toMillis(HUNG_AFTER_MINUTES)
}
