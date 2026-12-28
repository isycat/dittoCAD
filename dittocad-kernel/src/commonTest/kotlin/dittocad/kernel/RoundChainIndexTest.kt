package dittocad.kernel

import dittocad.kernel.construct.Arc
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.chainsByFace
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class RoundChainIndexTest {
    private class Names(private val names: Set<FaceName>) : Set<FaceName> by names {
        var visits = 0
            private set

        override fun iterator(): Iterator<FaceName> {
            visits++
            return names.iterator()
        }
    }

    private fun round(face: FaceName, chain: Set<FaceName>): Round =
        Round(face, setOf(FaceName("top")) to setOf(FaceName("wall")), Arc(1.0, PI / 2, true), emptySet(), chain)

    @Test
    fun aSharedRunIsReadOnceAndItsNamesAreNeverCopied() {
        listOf(10, 1000).forEach { size ->
            val names = (1..size).map { FaceName("round$it") }
            val run = Names(names.toSet())
            val chains = chainsByFace(names.map { round(it, run) })
            assertEquals(1, run.visits)
            assertEquals(names, chains.keys.toList())
            names.forEach { assertSame(run, chains[it]) }
        }
    }

    @Test
    fun aLaterReadingOfASharedFaceTakesPrecedence() {
        val a = FaceName("a")
        val b = FaceName("b")
        val c = FaceName("c")
        val run = setOf(a, b)
        val middle = round(c, setOf(b))
        val first = round(a, run)
        val last = round(b, run)
        val rounds = listOf(first, middle, last)
        val chains = chainsByFace(rounds)
        assertSame(run, chains[a])
        assertSame(run, chains[b])
        assertEquals(setOf(b, c), chains[c])
        assertEquals(listOf(a, b, c), chains.keys.toList())
    }
}
