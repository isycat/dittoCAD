package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * What a blend carried past the edge of a slanted top over a rounded corner is cut with: a chamfer's cut lifted off
 * its face along the face's normal, which the cutter's side stands on, and a fillet round the corner that touches the
 * flat side the corner runs on into only at the point where its contact passes from one onto the other.
 */
class LiftedCutTest {
    /** The rim of a top turned [TILT] about x where it meets an upright round of [ROUND] about the z axis. */
    private val rim = Ellipse(Frame(Vec3.ZERO, Vec3(0.0, cos(TILT), sin(TILT)), Vec3(-1.0, 0.0, 0.0)), ROUND / cos(TILT), ROUND)
    private val wall = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.Z), ROUND)

    /** The chamfer's cut on the wall, lifted: each point is the cut's, moved the lift along the wall's normal there. */
    @Test
    fun aLiftedCutLiesItsLiftOffTheCut() {
        val cut = NormalFoot(rim, wall, DISTANCE, -1.0)
        val lifted = cut.lifted(LIFT)
        listOf(0.3, 1.2, 2.0, 4.1).forEach { t ->
            val foot = cut.point(t)
            val expected = foot + wall.gradient(foot) * LIFT
            assertTrue(lifted.point(t).distanceTo(expected) <= CLOSE, "at $t the lifted cut lies at ${lifted.point(t)}, not $expected")
            assertEquals(t, lifted.parameter(lifted.point(t)), CLOSE, "the lifted cut's point at $t is found at its own parameter")
            val step = 1e-6
            val rate = (lifted.point(t + step) - lifted.point(t - step)) / (2 * step)
            assertTrue(lifted.derivative(t).distanceTo(rate) <= RATE, "at $t its derivative ${lifted.derivative(t)} is its rate $rate")
        }
    }

    /** A pipe round an ellipse that comes within its radius of a plane at one point only meets the plane at no curve. */
    @Test
    fun aPipeTouchingAPlaneAtAPointMeetsItAtNoCurve() {
        val spine = Ellipse(
            Frame(Vec3.ZERO, Vec3(0.0, cos(TILT), sin(TILT)), Vec3(-1.0, 0.0, 0.0)),
            (ROUND - BALL) / cos(TILT),
            ROUND - BALL,
        )
        val pipe = Pipe(spine, BALL, Plane(Frame.fromZ(Vec3.ZERO, Vec3.Z)), -PI)
        val side = Plane(Frame.fromZ(Vec3(ROUND, 0.0, 0.0), Vec3.X))
        listOf(2 * ROUND, BALL, NEAR).forEach { reach ->
            val touch = Vec3(ROUND, 0.0, 0.0)
            val region = Aabb(touch - Vec3(reach, reach, reach), touch + Vec3(reach, reach, reach))
            val met = intersect(side, pipe, Tolerance.DEFAULT, region)
            assertIs<SurfaceIntersection.Curves>(met)
            assertEquals(0, met.curves.size, "the pipe touches the flat side at one point, sought within $reach of it")
        }
    }

    private companion object {
        const val TILT = 15.0 * PI / 180
        const val ROUND = 6.0
        const val DISTANCE = 2.5
        const val LIFT = 5.0
        const val BALL = 2.01
        const val NEAR = 0.05
        const val CLOSE = 1e-9
        const val RATE = 1e-5
    }
}
