package dittocad.desktop

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A window thread held writes where every thread stands, the held one first and named, and when it answers again, how
 * long it was held and where samples of it found it; one that answers writes nothing. Waits on what the watch says it
 * has done, never on a clock.
 */
class FreezeWatchTest {
    @Test
    fun anAnsweringWindowThreadHasNothingWritten() {
        val folder = Files.createTempDirectory("freezes")
        val heard = LinkedBlockingQueue<Heard>()
        // Each note answered as it is handed over: answered however slow the machine is.
        val watch = FreezeWatch(folder, ask = Runnable::run, askEvery = 1L, stalledAfter = 1L, heard = heard::put)
        try {
            repeat(ANSWERS) { assertEquals(Heard.ANSWERED, heard.take(), "a window thread that answers is never told of") }
            assertEquals(0, watch.told)
            assertTrue(!Files.exists(folder.resolve(FREEZES)) || Files.readString(folder.resolve(FREEZES)).isEmpty())
        } finally {
            watch.close()
            folder.toFile().deleteRecursively()
        }
    }

    @Test
    fun aHeldWindowThreadHasEveryThreadsStackWritten() {
        val folder = Files.createTempDirectory("freezes")
        val window = Executors.newSingleThreadExecutor { Thread(it, "window") }
        val released = CountDownLatch(1)
        val heard = LinkedBlockingQueue<Heard>()
        val watch = FreezeWatch(
            folder,
            ask = { window.execute(it) },
            askEvery = 10L,
            stalledAfter = 50L,
            againAfter = 10_000L,
            sampleAfter = 10L,
            sampleEvery = 2L,
            sampledFrom = 20L,
            heard = heard::put,
        )
        val log = folder.resolve(FREEZES)
        try {
            // A note answered first, so the watch knows the window's thread.
            while (heard.take() != Heard.ANSWERED) continue
            window.execute { heldHere(released) }
            while (heard.take() != Heard.TOLD) continue
            assertTrue("heldHere" in Files.readString(log), "told where the held thread stands: ${Files.readString(log)}")
            released.countDown()
            while (heard.take() != Heard.SAMPLED) continue
            val text = Files.readString(log)
            assertTrue("FreezeWatchTest.heldHere" in text.substringAfter("sampled"), "sampled where it was held: $text")
            assertTrue(text.contains("\"window\" "), text)
            assertTrue(text.indexOf("(window)") < text.indexOf("\"freeze") || !text.contains("\"freeze"), "the window's thread first")
        } finally {
            released.countDown()
            watch.close()
            window.shutdown()
            folder.toFile().deleteRecursively()
        }
    }

    private fun heldHere(released: CountDownLatch) {
        released.await()
    }

    private companion object {
        // Notes answered one after another.
        const val ANSWERS = 5
    }
}
