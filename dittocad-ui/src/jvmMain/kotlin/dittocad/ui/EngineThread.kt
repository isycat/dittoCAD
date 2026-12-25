package dittocad.ui

import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.forgetLately
import java.awt.EventQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The engine's thread on the desktop (docs/threads.md): evaluations run there one at a time, so the window never
 * waits on the kernel. The UI thread waits for no result, however soon it might come: it keeps drawing the last
 * result, and [deliver] hands it the new one when it comes. Waiting even part of a frame for a quick result held each
 * frame of a chamfer edit back about 12 ms while the view turned (2026-11-13). A run started later supersedes the
 * earlier ones: one not yet started is skipped, and the result of one under way is dropped, so a quick run of edits
 * evaluates the latest; one apart, of a drag, under way when superseded is still handed over, for the window to show
 * the newest it has. A fault that stops a run is handed over as its result is: the window never waits on a run that
 * will not end. The work runs on [engine], the engine's own thread unless a test steps through it, when a
 * result done before the run returns is shown at once. Closed, its threads stop: what is queued on them is dropped,
 * with what it holds of the documents it was asked about.
 */
class EngineThread(
    private val deliver: (() -> Unit) -> Unit = { EventQueue.invokeLater(it) },
    private val engine: Executor = Executors.newSingleThreadExecutor { Thread(it, ENGINE).apply { isDaemon = true } },
    // What the window asks aside is waited for, as a fix pressed: it runs ahead of what nobody waits on.
    private val besides: Executor = Executors.newSingleThreadExecutor { Thread(it, BESIDES).apply { isDaemon = true } },
    private val behind: Executor = idle(BEHIND),
    private val opening: Executor = idle(OPENING),
) : Evaluations,
    AutoCloseable {
    private val asked = Asked()

    override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = start(work, done, apart = false, asked)

    override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) = start(work, done, apart = true, asked)

    override fun drop() = asked.drop()

    override fun ofOneDocument(): Evaluations = OneDocument()

    /** The runs asked for that supersede each other: the [latest], and the last of those dropped, which stop where they are. */
    private class Asked {
        val latest = AtomicLong()
        private val dropped = AtomicLong()

        fun drop() = dropped.set(latest.get())

        fun wanted(ticket: Long): Boolean = ticket > dropped.get()
    }

    /** One document's runs, on the same engine, superseding only each other: [latest] of their own. */
    private inner class OneDocument : Evaluations {
        private val asked = Asked()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = start(work, done, apart = false, asked)

        override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) = start(work, done, apart = true, asked)

        override fun drop() = asked.drop()

        override val hasBesides: Boolean get() = this@EngineThread.hasBesides

        override val behindWidth: Int get() = this@EngineThread.behindWidth

        override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) = this@EngineThread.runAside(work, done)

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) = this@EngineThread.runBehind(work, done)

        override fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) = this@EngineThread.runOpeningBehind(work, done)

        override val warming: Evaluations get() = this@EngineThread.warming

        override fun ofOneDocument(): Evaluations = this@EngineThread.ofOneDocument()
    }

    override val hasBesides: Boolean get() = true

    override fun close() {
        listOf(engine, besides, behind, opening).distinct().forEach { (it as? ExecutorService)?.shutdownNow() }
        // What was dropped unrun is work off the window's thread no longer.
        repeat(pending.getAndSet(0)) { OffWindow.end() }
        repeat(pendingBehind.getAndSet(0)) { OffWindow.end(behind = true) }
    }

    /** The work asked of these threads and not yet handed back ([OffWindow]): the window's, and that behind it. */
    private val pending = AtomicInteger()
    private val pendingBehind = AtomicInteger()

    /**
     * Counts the work [hand] hands off as begun, [behind] the window's where so; where the threads refuse it (an engine
     * closed), as ended again at once.
     */
    private inline fun <R> handingOff(behind: Boolean = false, hand: () -> R): R {
        (if (behind) pendingBehind else pending).incrementAndGet()
        OffWindow.begin(behind)
        try {
            return hand()
        } catch (refused: RejectedExecutionException) {
            handedBack(behind)
            throw refused
        }
    }

    private fun handedBack(behind: Boolean = false) {
        if ((if (behind) pendingBehind else pending).getAndUpdate { maxOf(0, it - 1) } > 0) OffWindow.end(behind)
    }

    // Half the processors, the rest left to the engine and the view, and no more than four: each holds copies of the
    // parts it asks about.
    override val behindWidth: Int get() = (PROCESSORS / 2).coerceIn(1, MOST_BEHIND)

    override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) = handed(work, done, besides)

    // On the engine's own thread, which then has kotl's script library set up and the evaluator warm for the first file.
    override val warming: Evaluations = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            handingOff { CompletableFuture.supplyAsync({ ended(work) }, engine) }.whenComplete { result, _ ->
                try {
                    result?.let { deliver { done(it) } }
                } finally {
                    handedBack()
                }
            }
        }
    }

    // The threads behind everything else live as long as the app, idle between pieces: each lets go of what a piece
    // kept for the asks after it, where a collision search's last pieces were held through the buggy's rest, 20 MB.
    override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) = handed(forgetting(work), done, behind, isBehind = true)

    override fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) = handed(forgetting(work), done, opening, isBehind = true)

    private fun <T : Any> forgetting(work: () -> T): () -> T = {
        try {
            work()
        } finally {
            forgetLately()
        }
    }

    private fun <T : Any> handed(work: () -> T, done: (T) -> Unit, on: Executor, isBehind: Boolean = false) {
        handingOff(isBehind) { CompletableFuture.supplyAsync(work, on) }.whenComplete { value, failure ->
            try {
                deliver {
                    if (failure != null) throw failure.cause ?: failure
                    done(value)
                }
            } finally {
                handedBack(isBehind)
            }
        }
    }

    private fun <T : Any> start(work: () -> T, done: (Result<T>) -> Unit, apart: Boolean, asked: Asked) {
        val latest = asked.latest
        val ticket = latest.incrementAndGet()
        // Dropped, it stops within a step of the kernel's work, and the next run starts.
        val stoppable = { ended { whileStillWanted({ asked.wanted(ticket) }, work) } }
        val result = handingOff {
            CompletableFuture.supplyAsync({ if (latest.get() == ticket && asked.wanted(ticket)) stoppable() else null }, engine)
        }
        // Done already only where the engine runs work as it is given it, as a test's does.
        if (!apart && result.isDone && !result.isCompletedExceptionally) {
            handedBack()
            result.join()?.let(done)
            return
        }
        // What a later run superseded is never handed over, its fault included: the later run stands for it. A run apart
        // that was under way when superseded is handed over still, newer than what is shown: a drag's result follows it.
        val stands = { asked.wanted(ticket) && (apart || latest.get() == ticket) }
        result.whenComplete { value, failure ->
            try {
                if (stands() && (value != null || failure != null)) {
                    deliver {
                        // What is no exception, as memory running out, is the UI thread's to raise.
                        if (failure != null) throw failure.cause ?: failure
                        if (stands()) value?.let(done)
                    }
                }
            } finally {
                handedBack()
            }
        }
    }

    companion object {
        /** The name of the engine's thread. */
        const val ENGINE = "dittoCAD engine"

        /** The name of the thread that works out what the window asks about the model beside the engine. */
        const val BESIDES = "dittoCAD measures"

        /** The name of the thread that works out what nobody waits on, as where parts collide. */
        const val BEHIND = "dittoCAD collisions"

        /** The name of the thread that finds behind the engine what a file opened holds, as its fillets. */
        const val OPENING = "dittoCAD opening"

        /** The most pieces of work behind everything else run side by side ([behindWidth]). */
        private const val MOST_BEHIND = 4

        // A thread of its own at the least priority: its work never takes a core the window or the engine wants.
        private fun idle(name: String): Executor = Executors.newSingleThreadExecutor {
            Thread(it, name).apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
    }
}
