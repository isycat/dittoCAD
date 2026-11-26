package dittocad.ui

import kotlin.test.Test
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
}
