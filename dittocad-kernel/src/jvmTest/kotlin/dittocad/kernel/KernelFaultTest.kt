package dittocad.kernel

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.refusingFaults
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** A stack run out in the kernel's work is that work's failure, said with the faces it was about, and stops nothing else. */
class KernelFaultTest {
    private fun deeper(depth: Long): Long = deeper(depth + 1) + 1

    @Test
    fun aStackRunOutIsTheWorksFailure() {
        val failed = assertIs<Outcome.Failed>(outcomeOf { deeper(0) })
        assertContains(failed.failure.message, "StackOverflowError")
    }

    @Test
    fun aStackRunOutInAMoveNamesTheFaceMoved() {
        val face = FaceName("box.top")
        val failed = assertIs<Outcome.Failed>(outcomeOf { refusingFaults(listOf(face), "moving a face") { deeper(0) } })
        assertEquals(listOf(face), failed.failure.faces)
        assertContains(failed.failure.message, "moving a face: StackOverflowError")
    }
}
