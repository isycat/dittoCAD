package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The Booleans a blend takes whose cutter can only end flat in the midst of the part: an end that is bound to be left
 * standing is seen before the cut, which is then not made.
 */
class StandingCutterEndWorkTest {
    /** A plate with one upright edge rounded, whose round the rim runs round between two straight stretches. */
    private fun plate(): Body {
        val plain = box(LONG, LONG, HIGH)
        val upright = plain.edges.single { it.midpoint.distanceTo(Vec3(LONG, LONG, HIGH / 2)) < NEAR }
        return Blends.fillet(plain, listOf(upright), ROUND, "round").orThrow()
    }

    private fun Body.topArc(): Edge = edges.single { it.curve is Circle && it.startVertex.position.z > HIGH - NEAR && !it.isClosed }

    private fun cutsOf(work: () -> Body?): Long {
        val before = Booleans.runs
        assertNull(work())
        return Booleans.runs - before
    }

    /** Straight on past the edge and round the closed path of the ball, every end lies in the plate. */
    @Test
    fun aFilletRunOnRoundIntoThePartIsNotCut() {
        val body = plate()
        val cuts = cutsOf { CarriedCut.goneOn(body, body.topArc(), Section.Round(SIZE), "round", Tolerance.DEFAULT) }
        assertEquals(0, cuts)
    }

    private companion object {
        const val LONG = 40.0
        const val HIGH = 10.0
        const val ROUND = 12.0
        const val SIZE = 1.0
        const val NEAR = 1e-6
    }
}
