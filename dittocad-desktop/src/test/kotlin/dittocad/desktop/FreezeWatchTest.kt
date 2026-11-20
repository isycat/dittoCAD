package dittocad.desktop

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A window thread held writes where every thread stands, the held one first and named, and when it answers again, how
 * long it was held and where samples of it found it; one that answers writes nothing. Waits on the watch's own notes,
 * never on a clock's reading.
 */
class FreezeWatchTest {
    @Test
    fun aHeldWindowThreadHasEveryThreadsStackWrittenAndAnAnsweringOneNothing() {
        val folder = Files.createTempDirectory("freezes")
        val window = Executors.newSingleThreadExecutor { Thread(it, "window") }
        val released = CountDownLatch(1)
        val watch = FreezeWatch(
            folder,
            ask = { window.execute(it) },
            askEvery = 10L,
            stalledAfter = 50L,
            againAfter = 10_000L,
            sampleAfter = 10L,
            sampleEvery = 2L,
            sampledFrom = 20L,
        )
        try {
            Thread.sleep(QUIET)
            assertEquals(0, watch.told, "a window thread that answers")
            window.execute { heldHere(released) }
            while (watch.told == 0) Thread.sleep(LOOK)
            released.countDown()
            val log = folder.resolve(FREEZES)
            while (!Files.readString(log).contains("sampled")) Thread.sleep(LOOK)
            val text = Files.readString(log)
            assertTrue(text.contains("\"window\" "), text)
            assertTrue(text.contains("heldHere"), "the held thread's stack: $text")
            assertTrue(text.substringAfter("sampled").contains("FreezeWatchTest.heldHere"), "where the samples found it: $text")
            assertTrue(text.indexOf("(window)") < text.indexOf("\"freeze") || !text.contains("\"freeze"), "the window's thread first")
        } finally {
            released.countDown()
            watch.close()
            window.shutdown()
            window.awaitTermination(1, TimeUnit.SECONDS)
        }
    }

    private fun heldHere(released: CountDownLatch) {
        released.await()
    }

    private companion object {
        const val QUIET = 200L
        const val LOOK = 10L
    }
}
