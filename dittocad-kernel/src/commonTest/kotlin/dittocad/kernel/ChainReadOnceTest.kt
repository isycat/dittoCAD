package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chain of fillets is read once for each of its faces among it: every face of a chain followed its chain anew and
 * asked every face of it whether it was a fillet among it, a chain's size squared over again, and a motor housing's
 * fillets were read so at every blend tried as its file opened.
 */
class ChainReadOnceTest {
    @Test
    fun eachFaceOfAChainIsReadOnceAmongIt() {
        val block = box(40.0, 30.0, 20.0)
        val rounded = Blends.fillet(block, block.edges, 3.0, "f").orThrow()
        val before = RoundWork.roundsIn
        val rounds = Rounds.withSwept(rounded)
        val asked = RoundWork.roundsIn - before
        assertEquals(12, rounds.size, "every edge's fillet is read")
        assertEquals(1, rounds.map { it.chain }.distinct().size, "the fillets and corners are one chain")
        assertTrue(asked <= ROUNDS_IN, "the chain's faces were read as fillets $asked times")
    }

    private companion object {
        // 182 where each face of the chain followed it anew.
        const val ROUNDS_IN = 60L
    }
}
