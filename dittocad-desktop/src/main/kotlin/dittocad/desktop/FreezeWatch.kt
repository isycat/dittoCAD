package dittocad.desktop

import java.awt.EventQueue
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant

/** The file a freeze's stacks are written to, in the app's folder, and the one before it. */
internal const val FREEZES = "freezes.log"
private const val FREEZES_BEFORE = "freezes.previous.log"

/** A freezes file grown past this many bytes becomes the one before it as the app starts. */
private const val FREEZES_MOST = 4_000_000L

private const val NANOS_IN_MILLI = 1_000_000L

/**
 * Watches the window's thread and, when it stops answering, writes where every thread stands to [FREEZES] in [folder],
 * with what the collector took meanwhile and how full the heap is, and a line in the error log naming it: a freeze the
 * owner meets arrives with its cause (2026-11-19, a click on a part of the RC buggy froze the app and left nothing).
 *
 * Every [askEvery] it hands the window's thread ([ask]) a note to answer, which costs it nothing it would notice. When
 * one goes unanswered for [stalledAfter], the stacks are written; again each [againAfter] it stays so, [mostTold] times
 * at most for one freeze; and once it answers, how long it was held. Only looks at the threads while one is held.
 *
 * A hold too short for the stacks, as a frame of half a second, is sampled instead: from [sampleAfter] on, the window's
 * thread's stack is read each [sampleEvery], and a hold of [sampledFrom] or more writes where those samples found it, by
 * our own methods and by where it stood (2026-11-20, frames of 300 and 770 ms on the RC buggy left nothing: under a
 * second, none was written).
 */
internal class FreezeWatch(
    folder: Path,
    private val ask: (Runnable) -> Unit = EventQueue::invokeLater,
    private val askEvery: Long = 100L,
    private val stalledAfter: Long = 1_000L,
    private val againAfter: Long = 5_000L,
    private val mostTold: Int = 6,
    private val sampleAfter: Long = 100L,
    private val sampleEvery: Long = 5L,
    private val sampledFrom: Long = 250L,
    /** Told each time the window's thread answers a note, a freeze is written, and a hold's samples are: a test waits on it. */
    private val heard: (Heard) -> Unit = {},
) : AutoCloseable {
    private val file: File = folder.resolve(FREEZES).also {
        Files.createDirectories(folder)
        if (Files.exists(it) && Files.size(it) > FREEZES_MOST) {
            Files.move(it, folder.resolve(FREEZES_BEFORE), StandardCopyOption.REPLACE_EXISTING)
        }
    }.toFile()

    @Volatile private var watching = true

    // When the note now waiting was handed over, and when the last was answered; on the watch's thread and the window's.
    @Volatile private var asked = 0L

    @Volatile private var answered = 0L

    @Volatile private var windowThread: Thread? = null

    /** How many freezes were written, for a test to read. */
    @Volatile var told: Int = 0
        private set

    // Ahead of the engine's threads: a large file meshed on every core starved it, and a 507 ms hold was sampled 3 times
    // in place of some 80 (the RC buggy opened, 2026-11-20).
    private val watch = Thread({ run() }, "dittoCAD freeze watch").apply {
        isDaemon = true
        priority = Thread.MAX_PRIORITY
        start()
    }

    private fun now() = System.nanoTime() / NANOS_IN_MILLI

    private fun run() {
        while (watching) {
            val start = now()
            asked = start
            // A note the window cannot take, as it closes, ends the watch.
            val handed = runCatching {
                ask(
                    Runnable {
                        windowThread = Thread.currentThread()
                        answered = now()
                    },
                )
            }
            if (handed.isFailure) return
            waitedOut(start)
            heard(Heard.ANSWERED)
            sleep(askEvery)
        }
    }

    /** Waits until the note handed over at [start] is answered, telling of the hold while it lasts and once it ends. */
    private fun waitedOut(start: Long) {
        // When the stacks are next written while the note waits.
        var due = start + stalledAfter
        var times = 0
        val gcAtAsk = collected()
        var gcBefore = gcAtAsk
        val samples = HeldSamples()
        while (watching && answered < asked) {
            if (times < mostTold && now() >= due) {
                val gc = collected()
                tell(now() - start, gc - gcBefore)
                gcBefore = gc
                due = now() + againAfter
                times++
            }
            val sampling = now() - start >= sampleAfter
            if (sampling) windowThread?.let { samples.take(it) }
            sleep(if (sampling) sampleEvery else askEvery / 2)
        }
        val held = now() - start
        if (times > 0) {
            val line = "window thread answered again after $held ms"
            append(line)
            System.err.println("${Instant.now()} $line")
        }
        if (held >= sampledFrom && samples.count > 0) {
            append(samples.told("=== ${Instant.now()} window thread held $held ms; collector ${collected() - gcAtAsk} ms of it"))
            heard(Heard.SAMPLED)
        }
    }

    /** The collector's total time, in milliseconds, over all its collectors. */
    private fun collected(): Long = ManagementFactory.getGarbageCollectorMXBeans().sumOf { it.collectionTime.coerceAtLeast(0L) }

    private fun tell(held: Long, gcMillis: Long) {
        val memory = ManagementFactory.getMemoryMXBean().heapMemoryUsage
        val holder = windowThread
        val text = buildString {
            appendLine(
                "=== ${Instant.now()} window thread held $held ms; collector $gcMillis ms since the last look; heap ${memory.used shr 20} of ${memory.max shr 20} MB",
            )
            // The window's thread first, then those at work, then the rest.
            val stacks = Thread.getAllStackTraces().filterKeys { it !== watch }.entries
                .sortedBy { (thread, _) ->
                    if (thread === holder) {
                        0
                    } else if (thread.state == Thread.State.RUNNABLE) {
                        1
                    } else {
                        2
                    }
                }
            stacks.forEach { (thread, stack) ->
                appendLine("\"${thread.name}\" ${thread.state}${if (thread === holder) " (window)" else ""}")
                stack.forEach { appendLine("    at $it") }
            }
        }
        append(text)
        told++
        heard(Heard.TOLD)
        System.err.println("${Instant.now()} window thread held $held ms: every thread's stack written to ${file.path}")
    }

    private fun append(text: String) = runCatching { file.appendText(text + System.lineSeparator()) }

    private fun sleep(millis: Long) = runCatching { Thread.sleep(millis) }

    override fun close() {
        watching = false
        watch.interrupt()
        watch.join(CLOSING)
    }

    private companion object {
        // How long closing waits for the watch to end, in milliseconds.
        const val CLOSING = 1_000L
    }
}

/** What a [FreezeWatch] has done: a note answered, a freeze's stacks written, a hold's samples written. */
internal enum class Heard { ANSWERED, TOLD, SAMPLED }

/** Where a held window thread's stack was found, sample by sample: by each of our methods, and by the frame it stood in. */
private class HeldSamples {
    private val within = HashMap<String, Int>()
    private val stood = HashMap<String, Int>()

    var count = 0
        private set

    fun take(thread: Thread) {
        val stack = thread.stackTrace.takeIf { it.isNotEmpty() } ?: return
        count++
        stood.merge("${stack[0].className}.${stack[0].methodName}", 1, Int::plus)
        stack.filter { it.className.startsWith(OURS) }.map { "${it.className.substringAfterLast('.')}.${it.methodName}" }
            .distinct().forEach { within.merge(it, 1, Int::plus) }
    }

    fun told(heading: String): String = buildString {
        appendLine("$heading; sampled $count times")
        appendLine("Ours, with all within each:")
        within.entries.sortedByDescending { it.value }.take(SHOWN).forEach { appendLine("    ${it.value} ${it.key}") }
        appendLine("Where it stood:")
        stood.entries.sortedByDescending { it.value }.take(SHOWN).forEach { appendLine("    ${it.value} ${it.key}") }
    }

    private companion object {
        const val OURS = "dittocad."
        const val SHOWN = 20
    }
}
