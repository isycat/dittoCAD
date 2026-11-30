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

    /**
     * A collision search's end: the heap held 3.1 of 4.4 GB after its last collection, most of it garbage the collector
     * had not yet taken, and nothing was handed back; the collections at rest took it to 1.36 GB, the heap left at 4.4
     * (the RC buggy on the PC, 2026-11-30). While what the heap holds still falls, the rest waits for it to settle.
     */
    @Test
    fun aRestWaitsWhileWhatTheHeapHoldsStillFalls() {
        assertEquals(RestStep.WAIT, restStep(committed = 4_432 * mb, held = 3_112 * mb, heldBefore = null))
        assertEquals(RestStep.WAIT, restStep(committed = 4_432 * mb, held = 3_036 * mb, heldBefore = 3_112 * mb))
        assertEquals(RestStep.COLLECT, restStep(committed = 4_432 * mb, held = 1_358 * mb, heldBefore = 1_552 * mb))
    }

    @Test
    fun aRestEndsOnceWhatTheHeapHoldsNoLongerFalls() {
        assertEquals(RestStep.DONE, restStep(committed = 1_000 * mb, held = 700 * mb, heldBefore = 700 * mb))
        assertEquals(RestStep.DONE, restStep(committed = 1_000 * mb, held = 720 * mb, heldBefore = 700 * mb))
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
