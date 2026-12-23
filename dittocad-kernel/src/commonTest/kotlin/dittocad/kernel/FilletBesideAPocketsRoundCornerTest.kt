package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of a shaft's rim where it runs along a shallow notch whose inner corner is rounded: the ball reaches further
 * in than the notch is deep, and the round corner stands in its way as the notch's flat walls do. Only flat walls held
 * the cutter back, and it took what lies behind the corner.
 */
class FilletBesideAPocketsRoundCornerTest {
    private fun notched(): Body {
        val shaft = Solids.cylinder(SHAFT, 10.0, "shaft").orThrow()
        val slant = 1 / sqrt(2.0)
        val corner = Vec3(SHAFT + 0.17 - CORNER / slant, 0.0, 0.5)
        val block = Solids.box(Vec3(2.0, 2.0, 2.1), "block", Frame(corner, Vec3(slant, -slant, 0.0), Vec3(slant, slant, 0.0))).orThrow()
        val upright = block.edges.single { it.curve is Line && it.midpoint.distanceTo(corner + Vec3.Z * 1.05) <= 1e-9 }
        val cutter = Blends.fillet(block, listOf(upright), CORNER, "corner").orThrow()
        return Booleans.subtract(shaft, cutter).orThrow()
    }

    @Test
    fun theCutStopsAtTheRoundCorner() {
        val body = notched()
        val rim = body.edges.single { edge ->
            (edge.curve as? Circle)?.let { abs(it.radius - SHAFT) <= 1e-9 } == true && abs(edge.midpoint.z - 2.6) <= 1e-9
        }
        val made = Blends.filletMade(body, listOf(rim), RADIUS, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(TAKEN, MassProperties.of(body).volume - MassProperties.of(made).volume, TAKEN / 1000)
    }

    private companion object {
        const val SHAFT = 15.0
        const val CORNER = 0.3
        const val RADIUS = 0.5

        // The torus the ball leaves, summed over the notch: what stands between it and the notch's roof.
        const val TAKEN = 0.013167
    }
}
