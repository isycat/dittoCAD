package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The fillet round the floor of a pocket with rounded corners, filled in piece by piece. Each straight piece of the
 * floor's edge runs on smoothly into the round of a corner at both ends. The rounds were taken for walls the piece ends
 * on, and their cylinders cut its filling away, leaving the cutter's ends as faces.
 */
class FloorOfARoundedPocketTest {
    /** A plate with a pocket 3 mm deep and 6 mm square, with corners of 1.5 mm. */
    private fun pocketed(): Body {
        val plate = Solids.box(Vec3(12.0, 12.0, 5.0), "plate").orThrow()
        val sharp = Solids.box(Vec3(SIDE, SIDE, 4.0), "pocket", Frame(Vec3(3.0, 3.0, FLOOR), Vec3.X, Vec3.Y)).orThrow()
        val upright = sharp.edges.filter { edge ->
            edge.curve is Line && abs(edge.startVertex.position.z - edge.endVertex.position.z) > 1.0
        }
        val pocket = Blends.fillet(sharp, upright, CORNER, "corner").orThrow()
        return Booleans.subtract(plate, pocket).orThrow()
    }

    @Test
    fun theFilletRunsRoundTheWholeFloor() {
        val body = pocketed()
        val round = body.edges.filter { edge ->
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { abs(it.z - FLOOR) <= 1e-9 }
        }
        assertEquals(8, round.size)
        val made = checkNotNull(CarriedCut.of(body, round, Section.Round(RADIUS), "round", Tolerance.DEFAULT))
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        // The corner between a square and its inscribed quarter round, along the straights and turned inside the corners.
        val section = (1 - PI / 4) * RADIUS * RADIUS
        val out = RADIUS * (10 - 3 * PI) / (12 - 3 * PI)
        val expected = section * (4 * (SIDE - 2 * CORNER) + 2 * PI * (CORNER - out))
        assertEquals(expected, MassProperties.of(made).volume - MassProperties.of(body).volume, 1e-6)
    }

    private companion object {
        const val FLOOR = 2.0
        const val SIDE = 6.0
        const val CORNER = 1.5
        const val RADIUS = 0.5
    }
}
