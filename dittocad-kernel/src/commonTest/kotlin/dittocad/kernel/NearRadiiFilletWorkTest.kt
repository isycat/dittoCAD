package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.diagnostics.wanting
import dittocad.kernel.geometry.ContactWork
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A fillet on an edge next to a round a hair smaller than it eases down to nothing round the round's end, on a spine
 * whose centres pass the round's axis. Its contacts' extremes are found in work bounded by how the contacts really turn:
 * a bound on their turn taken once for a whole piece, a hundred thousand times too large there, kept millions of spans
 * of every halving and ran out of memory.
 */
class NearRadiiFilletWorkTest {
    private fun top(body: Body) = body.faces.single { it.name == FaceName("block.top") }.edges

    private fun filleted(apart: Double): Body {
        val block = box(40.0, 30.0, 10.0, name = "block")
        val rounded = Blends.fillet(block, listOf(top(block).first()), RADIUS, "first").orThrow()
        val next = top(rounded).first { edge -> rounded.faces.none { it.name.value.startsWith("first") && edge in it.edges } }
        return Blends.fillet(rounded, listOf(next), RADIUS + apart, "second").orThrow()
    }

    @Test
    fun aFilletAHairLargerThanTheRoundBesideItIsBuiltInBoundedWork() = APART.forEach { apart ->
        val before = ContactWork.rates
        val body = wanting({ ContactWork.rates - before <= RATES }) { filleted(apart) }
        val asked = ContactWork.rates - before
        checkedProperties(body)
        assertTrue(asked <= RATES, "radii $apart apart: the contacts' extremes took $asked rates")
    }

    private companion object {
        const val RADIUS = 1.0

        // A hair larger, and smaller, than the round: only a larger fillet eases round the round's end.
        val APART = listOf(1e-3, 1e-5, 1e-7, -1e-5)
        const val RATES = 2_000L
    }
}
