package dittocad.kernel

import dittocad.kernel.construct.leastSquares
import dittocad.kernel.construct.meetingSteps
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A step towards where three faces meet, one of them a spline whose distance's gradient past its border is some 10^14
 * long, where the nearest point leaps along the border: the magnet door stop's face10 moved in. Summed as they came,
 * that row swamped the other two and the step came out as no point at all, the kernel then stopping on a fault of its
 * own where it looked for that point on the spline.
 */
class LeastSquaresScaleTest {
    @Test
    fun aRowFarLongerThanTheOthersStillLeavesThemTheirSay() {
        val rows = listOf(
            Vec3(0.9369027035505314, 0.34959022308941246, 0.0),
            Vec3(-2.574141154854547E14, 8.789152440439708E13, -1.099315411580706E14),
            Vec3(0.9657369790370038, -0.13754681258328305, 0.22007490013325276),
        )
        val values = listOf(2.9371589262568882, 2.5005802235086185, 2.623598380233189)
        val step = leastSquares(rows, values)
        assertTrue(step.isFinite, "the step is a point: $step")
        rows.zip(values).forEach { (row, value) ->
            val miss = abs((row dot step) - value) / row.length
            assertTrue(miss <= 1e-9, "each row holds, at its own length: missed by $miss")
        }
    }

    @Test
    fun stepsThatRunOffToNoPointEndWhereTheyStood() {
        val start = Vec3(1.0, 2.0, 3.0)
        val flat = Plane(Frame.fromZ(Vec3.ZERO, Vec3(0.0, 0.0, 1.0)))
        val nowhere = Vec3(Double.NaN, 0.0, 0.0)
        assertTrue(meetingSteps(listOf(flat), nowhere, STEPS) === nowhere, "a start that is no point is given back")
        assertTrue(abs(meetingSteps(listOf(flat), start, STEPS).z) <= 1e-12, "a plane is reached")
    }

    private companion object {
        const val STEPS = 20
    }
}
