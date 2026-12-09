package dittocad.render

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** States shown from each of the threads that show them at once. */
private const val STATES = 20_000
private const val THREADS = 4

/** One frame in this many fails as it is presented, and one in this many finds nothing to present on. */
private const val FAILS_EVERY = 997
private const val UNREADY_EVERY = 31

/**
 * Frames go on being presented whatever happens to one of them (report 398: once, on a loaded machine, a drag presented
 * no frame for 30 s). States are shown from several threads at once while presenting fails for some and finds nothing
 * to present on for others; after each burst the state shown last must come to be presented, and no burst may end with
 * the driver stalled. Counted, never timed: the frames' thread is waited on by a task queued behind what it has, and a
 * show that presents nothing at all is a stall.
 */
class FrameDriverStressTest {
    @Test
    fun framesGoOnWhateverHappensToOneOfThem() {
        // What a failing frame throws ends its task and is the thread's to report: kept out of the test's output.
        val worker = Executors.newSingleThreadExecutor {
            Thread(it, "frames").apply {
                isDaemon = true
                setUncaughtExceptionHandler { _, _ -> }
            }
        }
        val showers = Executors.newFixedThreadPool(THREADS)
        val tried = AtomicInteger()
        val lastPresented = AtomicInteger(-1)
        val driver = FrameDriver<Int>(
            worker::execute,
            { a, b -> a == b },
            { state ->
                val n = tried.incrementAndGet()
                check(n % FAILS_EVERY != 0) { "a frame that fails" }
                (n % UNREADY_EVERY != 0).also { if (it) lastPresented.set(state) }
            },
        )
        // Everything queued on the frames' thread has run, including the drain a failed frame queues behind it: what a
        // show handed it has been presented or failed, and nothing is due.
        val presentedAll = {
            do worker.submit {}.get() while (driver.presenting)
        }
        var stalls = 0
        repeat(STATES / 1000) { burst ->
            val last = burst * 1000 + 999
            val done = (0 until THREADS).map { thread ->
                showers.submit { for (state in burst * 1000 + thread until last step THREADS) driver.show(state) }
            }
            done.forEach { it.get() }
            // The last state comes to be presented: shown again, as the window shows it at every one of its frames, until
            // it is, or until a show tries no frame at all, which is the driver stalled.
            var moved = true
            while (lastPresented.get() != last && moved) {
                val before = tried.get()
                driver.show(last)
                presentedAll()
                moved = tried.get() > before
            }
            if (lastPresented.get() != last) stalls++
        }
        // Shows that come faster than frames are presented are merged, so the bursts may try fewer than FAILS_EVERY frames:
        // new states one at a time until one has failed, so a failure is always among them.
        var next = STATES
        repeat(FAILS_EVERY) {
            if (driver.failures == 0) {
                driver.show(next++)
                presentedAll()
            }
        }
        showers.shutdownNow()
        worker.shutdownNow()
        assertEquals(0, stalls, "bursts after which the state shown last was never presented")
        assertTrue(driver.failures > 0, "some frames failed as they were presented: ${driver.failures}")
    }
}
