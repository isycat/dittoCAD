package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A solid's fillets are read once, whoever asks: finding a file's blends asks a solid's fillets to list them, to take
 * one off, and again for each delete of a chamfer, and read the same solid anew each time.
 */
class FilletsReadOnceTest {
    @Test
    fun aSolidsFilletsAreReadOnceForEveryoneAsking() {
        val block = box(40.0, 30.0, 20.0)
        val rounded = Blends.fillet(block, Blends.edgesBetween(block, FaceName("box.top"), FaceName("box.side0")), 3.0, "f").orThrow()
        val fillet = Rounds.withSwept(rounded).single().face
        val before = RoundWork.readings
        val listed = Rounds.withSwept(rounded)
        assertTrue(Rounds.remove(rounded, setOf(fillet)) is Outcome.Done, "the fillet comes off")
        assertTrue(Heals.deleteFaces(rounded, setOf(fillet)) is Outcome.Done, "the fillet is deleted")
        assertEquals(listOf(fillet), listed.map { it.face })
        assertEquals(0L, RoundWork.readings - before, "the solid's fillets were read again")
    }
}
