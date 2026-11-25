package dittocad.kernel

import dittocad.kernel.topology.reachable
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What is reachable from a seed is found ring by ring without the set of those seen copied at each ring: a shell's faces
 * were gathered so, and a solid of hundreds of faces many rings deep copied the set for each ring, at each check of what
 * a blend made of it. Counted in the bytes made for each item reached along a chain, where each ring holds one.
 */
@Alone
class ReachableWorkJvmTest {
    @Test
    fun whatIsReachableIsFoundWithoutCopyingWhatWasSeenAtEachRing() {
        val neighbours = { at: Int -> listOf(at - 1, at + 1).filter { it in 0 until CHAIN } }
        repeat(WARM_UP) { reachable(CHAIN / 2, neighbours) }
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val start = threads.currentThreadAllocatedBytes
        val found = reachable(CHAIN / 2, neighbours)
        val each = (threads.currentThreadAllocatedBytes - start) / CHAIN
        assertEquals((0 until CHAIN).toSet(), found.toSet())
        assertEquals(CHAIN, found.size)
        assertTrue(each < MOST_BYTES, "$each bytes for each of $CHAIN reached")
    }

    private companion object {
        const val CHAIN = 4_000
        const val WARM_UP = 3
        const val MOST_BYTES = 400
    }
}
