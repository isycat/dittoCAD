package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/** Wedges that differ only past the edge's ends are cut until one fails beside the edge itself, where every other would too. */
class FullWedgeCutsTest {
    private val cuts = FullWedgeCuts { it.x in 0.0..1.0 }
    private var tried = 0

    private fun failing(kind: FailureKind, x: Double): Outcome<Nothing> = outcomeOf {
        cuts.cut {
            tried++
            fail(kind, "not met", listOf(Vec3(x, 0.0, 0.0)))
        }
    }

    private fun making(): Outcome<Int> = outcomeOf { cuts.cut { ++tried } }

    @Test
    fun noneIsCutAfterOneFailedBesideTheEdge() {
        val first = failing(FailureKind.UNSUPPORTED_GEOMETRY, 0.5)
        assertEquals<Outcome<Int>>(first, making())
        assertEquals(1, tried)
    }

    @Test
    fun theNextIsCutAfterOneFailedPastTheEnd() {
        failing(FailureKind.UNSUPPORTED_GEOMETRY, 1.5)
        assertEquals<Outcome<Int>>(Outcome.Done(2), making())
    }

    @Test
    fun theNextIsCutAfterOneWhoseResultWasNoSolid() {
        failing(FailureKind.NON_MANIFOLD_RESULT, 0.5)
        assertEquals<Outcome<Int>>(Outcome.Done(2), making())
    }
}
