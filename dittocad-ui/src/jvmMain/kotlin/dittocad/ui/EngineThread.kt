package dittocad.ui

import java.awt.EventQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The engine's thread on the desktop (docs/threads.md): evaluations run there one at a time, so the window never
 * waits on the kernel. The UI thread waits up to [patience] for a result, so an edit that evaluates within a frame
 * shows its result in that frame; a slower result is handed to the UI thread by [deliver] when it comes. A run started
 * later supersedes the earlier ones: one not yet started is skipped, and the result of one under way is dropped. The
 * work runs on [engine], the engine's own thread unless a test steps through it.
 */
class EngineThread(
    private val deliver: (() -> Unit) -> Unit = { EventQueue.invokeLater(it) },
    private val patience: Duration = PATIENCE,
    private val engine: Executor = Executors.newSingleThreadExecutor { Thread(it, ENGINE).apply { isDaemon = true } },
    private val besides: Executor = Executors.newSingleThreadExecutor {
        Thread(it, BESIDES).apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    },
) : Evaluations {
    private val latest = AtomicLong()

    override fun <T : Any> run(work: () -> T, done: (T) -> Unit) = start(work, done, apart = false)

    override fun <T : Any> runApart(work: () -> T, done: (T) -> Unit) = start(work, done, apart = true)

    override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
        CompletableFuture.supplyAsync(work, besides).whenComplete { value, failure ->
            deliver {
                if (failure != null) throw failure.cause ?: failure
                done(value)
            }
        }
    }

    private fun <T : Any> start(work: () -> T, done: (T) -> Unit, apart: Boolean) {
        val ticket = latest.incrementAndGet()
        val result = CompletableFuture.supplyAsync({ if (latest.get() == ticket) work() else null }, engine)
        try {
            if (!apart) result.get(patience.inWholeMicroseconds, TimeUnit.MICROSECONDS)
        } catch (_: TimeoutException) {
            // Slower than a frame: handed over when it comes, below.
        }
        if (!apart && result.isDone) {
            result.join()?.let(done)
            return
        }
        // What a later run superseded is never handed over, its failure included: the later run stands for it.
        result.whenComplete { value, failure ->
            if (latest.get() == ticket && (value != null || failure != null)) {
                deliver {
                    // A failure in the engine is the UI thread's to raise, as it would be had the work run there.
                    if (failure != null) throw failure.cause ?: failure
                    if (latest.get() == ticket) value?.let(done)
                }
            }
        }
    }

    companion object {
        /** The name of the engine's thread. */
        const val ENGINE = "dittoCAD engine"

        /** The name of the thread that works out what the window asks about the model beside the engine. */
        const val BESIDES = "dittoCAD measures"

        // A little under a frame at 60 Hz: an edit that evaluates in this time shows its result in the same frame.
        private val PATIENCE = 12.milliseconds
    }
}
