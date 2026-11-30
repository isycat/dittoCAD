package dittocad.ui

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeapRestTest {
    private val mb = 1L shl 20

    @Test
    fun aHeapFarLargerThanWhatItHoldsIsHandedBack() {
        assertTrue(worthHandingBack(committed = 9_500 * mb, held = 700 * mb))
    }

    @Test
    fun aHeapCloseToWhatItHoldsIsKept() {
        assertFalse(worthHandingBack(committed = 1_000 * mb, held = 700 * mb))
    }

    @Test
    fun aSmallHeapIsKeptHoweverLittleItHolds() {
        assertFalse(worthHandingBack(committed = 200 * mb, held = 10 * mb))
    }

    /**
     * The collection is asked for on a thread of its own, the caller never waiting on it: the window's thread asked as
     * each collision search ended and stood 370 to 780 ms in it (the RC buggy on the PC, 2026-11-26). Asks while one waits
     * to begin come to that one.
     */
    @Test
    fun theCollectionIsAskedForOffTheCallersThread() {
        val asking = CountDownLatch(1)
        val release = CountDownLatch(1)
        var askedOn: Thread? = null
        var asks = 0
        handOff {
            askedOn = Thread.currentThread()
            asks++
            asking.countDown()
            release.await(WAIT, TimeUnit.SECONDS)
        }
        // Returned while the ask is still held: the caller waited on none of it.
        assertTrue(asking.await(WAIT, TimeUnit.SECONDS), "the ask ran")
        assertTrue(askedOn !== Thread.currentThread(), "asked on ${askedOn?.name}")
        val queued = CountDownLatch(1)
        repeat(ASKS) { handOff { asks++.also { queued.countDown() } } }
        release.countDown()
        assertTrue(queued.await(WAIT, TimeUnit.SECONDS), "the next ask ran")
        Thread.sleep(SETTLE)
        assertEquals(2, asks, "asks while one waited came to it")
    }

    private companion object {
        const val WAIT = 10L
        const val ASKS = 5
        const val SETTLE = 200L
    }
}
