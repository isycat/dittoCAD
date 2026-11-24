package dittocad.kernel

import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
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
 * What a blend carried past the edge of a slanted top over a rounded corner is cut with: a cutter's side square to the
 * chord between a chamfer's cuts, and a fillet round the corner that touches the
 * flat side the corner runs on into only at the point where its contact passes from one onto the other.
 */
class CutterSideTest {
    /** The rim of a top turned [TILT] about x where it meets an upright round of [ROUND] about the z axis. */
    private val rim = Ellipse(Frame(Vec3.ZERO, Vec3(0.0, cos(TILT), sin(TILT)), Vec3(-1.0, 0.0, 0.0)), ROUND / cos(TILT), ROUND)
    private val wall = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.Z), ROUND)
    private val top = Plane(Frame(Vec3.ZERO, Vec3(0.0, cos(TILT), sin(TILT)), Vec3(-1.0, 0.0, 0.0)))

    /**
     * The far curve of a chamfer's cutter side on the wall: each point lies the lift from the cut on the wall, square to
     * the chord between the two cuts, towards the edge the chamfer cuts away, and is found at its own parameter.
     */
    @Test
    fun aCutterSideRunsSquareToTheChord() {
        val onWall = NormalFoot(rim, wall, DISTANCE, -1.0)
        val onTop = listOf(1.0, -1.0).map { NormalFoot(rim, top, DISTANCE, it) }
            .first { ((it.point(0.0) - rim.point(0.0)) dot rim.point(0.0)) < 0.0 }
        val side = ChordSide(onWall, onTop, rim, poleInside = false, lift = LIFT, over = 0.0..2 * PI)
        listOf(0.3, 1.2, 2.0, 4.1).forEach { t ->
            val (foot, across) = onWall.point(t) to onTop.point(t)
            val out = side.point(t) - foot
            assertEquals(LIFT, out.length, CLOSE, "at $t the side lies the lift from the cut")
            assertEquals(0.0, out dot (across - foot), CLOSE, "at $t the side runs square to the chord")
            assertTrue((out dot (rim.point(t) - foot)) > 0.0, "at $t the side runs towards the edge the chamfer cuts away")
            assertEquals(t, side.parameter(side.point(t)), CLOSE, "the side's point at $t is found at its own parameter")
            val step = 1e-6
            val rate = (side.point(t + step) - side.point(t - step)) / (2 * step)
            assertTrue(side.derivative(t).distanceTo(rate) <= RATE, "at $t its derivative ${side.derivative(t)} is its rate $rate")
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
