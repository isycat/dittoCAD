package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.chainsOf
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A chain of fillets is read from each of its fillets, and where radii a file writes a hair apart in turn are alike two
 * by two but not end to end, fillets of one chain read it apart. Asked for, they are one chain all the same, and that
 * chain asked for again is the very same: taking fillets off asks for chains again, and two readings of one chain
 * asked for again and again overflowed the stack opening a file of many parts.
 */
class ChainReadingsTest {
    /** A block with its top's four edges rounded one after another, each fillet running on into the next at a corner. */
    private fun rimmed(): Body {
        val block = box(40.0, 30.0, 10.0, name = "block")
        val top = { body: Body -> body.faces.single { it.name == FaceName("block.top") }.edges }
        return (0 until SIDES).fold(block) { body, i ->
            val edge = top(body).first { edge -> body.faces.none { it.name.value.startsWith("rim") && edge in it.edges } }
            Blends.fillet(body, listOf(edge), 1.0, "rim$i").orThrow()
        }
    }

    @Test
    fun filletsOfOneChainReadingItApartAreOneChain() {
        val rounds = Rounds.withSwept(rimmed())
        assertEquals(SIDES, rounds.size, "the four fillets")
        assertEquals(setOf(SIDES), rounds.map { it.chain.size }.toSet(), "each reads the four as its chain")
        // Each reads only itself and its neighbours along the rim as its chain, as radii a hair apart in turn are read.
        val order = rounds.map { it.face }
        val apart = rounds.mapIndexed { i, round ->
            val beside = listOf(i - 1, i, i + 1).filter { it in order.indices }.mapTo(HashSet()) { order[it] }
            Round(round.face, round.sides, round.arc, round.rails, beside)
        }
        val asked = chainsOf(apart, setOf(order.first()))
        assertEquals(listOf(order.toSet()), asked.map { chain -> chain.mapTo(HashSet()) { it.face } }, "one chain of all four")
        val again = chainsOf(apart, asked.single().mapTo(HashSet()) { it.face })
        assertEquals(
            asked.map { chain ->
                chain.map { it.face }
            },
            again.map { chain -> chain.map { it.face } },
            "the same chain asked again",
        )
    }

    private companion object {
        const val SIDES = 4
    }
}
