package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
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

    /**
     * A face asked about as a fillet once its body's fillets are all read, as a file's blends are found as it opens and
     * then each blend row asks of its own faces, is not read again: every row's faces were read a second time.
     */
    @Test
    fun aFaceOfABodyReadWholeIsNotReadAgain() {
        val block = box(40.0, 30.0, 20.0)
        val rounded = Blends.fillet(block, block.edges, 3.0, "f").orThrow()
        val rounds = Rounds.withSwept(rounded)
        val before = RoundWork.roundsIn
        val asked = rounds.map { Rounds.roundOf(rounded, it.face) }
        assertEquals(0, RoundWork.roundsIn - before, "the faces read again")
        assertEquals(rounds.map { it.radius }, asked.map { it?.radius }, "each face the fillet it read as")
    }

    /**
     * Nor is a face of the body renamed, as each part that holds a file's solid evaluates it with its faces named into the
     * part: the file's blends were found on the solid as it opened and every one read again on each part's copy.
     */
    @Test
    fun aFaceOfTheBodyRenamedIsNotReadAgain() {
        val block = box(40.0, 30.0, 20.0)
        val rounded = Blends.fillet(block, block.edges, 3.0, "f").orThrow()
        val rounds = Rounds.withSwept(rounded)
        val named = rounded.renamed { FaceName("part/" + it.value) }
        val before = RoundWork.roundsIn
        val asked = rounds.map { Rounds.roundOf(named, FaceName("part/" + it.face.value)) }
        assertEquals(0, RoundWork.roundsIn - before, "the faces read again")
        assertEquals(
            rounds.map {
                "part/" + it.face.value
            },
            asked.map { it?.face?.value },
            "each face the fillet it read as, by its new name",
        )
        assertEquals(
            rounds.map { round -> round.chain.map { "part/" + it.value }.toSet() },
            asked.map { round -> round?.chain?.map { it.value }?.toSet() },
            "each chain by its new names",
        )
    }

    private companion object {
        // 182 where each face of the chain followed it anew.
        const val ROUNDS_IN = 60L
    }
}
