package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An arc far wider than a round it passes through goes in and out again within a few degrees of itself: it meets the
 * round at each, as a wide wall's chamfered edge does the fillet run on from the small corner round beside it.
 */
class WideArcAcrossANarrowRoundTest {
    @Test
    fun anArcThroughARingsTubeMeetsItGoingInAndComingOut() {
        val round = Torus(Frame.WORLD, RING, TUBE)
        // Through the middle of the tube, square to its own way there, wherever along the arc that comes.
        val circle = Circle(Frame(Vec3(RING, 0.0, 0.0) - Vec3(0.0, 0.0, WIDE), Vec3(0.0, 0.0, 1.0), Vec3(1.0, 0.0, 0.0)), WIDE)
        repeat(PLACES) { place ->
            val start = -SPAN * (place + 1) / (PLACES + 1)
            val met = curveSurfaceContact(circle, start, start + SPAN, round, TOLERANCE).parameters
            assertEquals(2, met.size, "contacts of the arc from $start")
            assertTrue(met.all { abs(round.signedDistance(circle.point(it))) <= TOLERANCE.linear }, "contacts off the round")
        }
    }

    private companion object {
        val TOLERANCE = Tolerance.DEFAULT
        const val RING = 30.0
        const val TUBE = 0.5
        const val WIDE = 200.0
        const val SPAN = 0.12
        const val PLACES = 9
    }
}
