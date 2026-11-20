package dittocad.viewport

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FlightTest {
    private val camera = Camera(Vec3(1.0, 2.0, 3.0), 100.0, yaw = -0.9, pitch = 0.4, projection = Projection.PERSPECTIVE)
    private val pivot = Vec3(10.0, -5.0, 8.0)
    private val size = 800 to 600

    private fun Camera.pixelOf(p: Vec3) = checkNotNull(project(p, size.first, size.second)).pixel

    @Test
    fun aStillCapLeavesTheCameraAsItIs() {
        assertSame(camera, camera.flown(SixAxis.STILL, 0.016, pivot))
        // Drift within the dead zone, and a sideways tilt, which a camera without roll has no use for.
        assertSame(camera, camera.flown(SixAxis(tx = 0.03, rz = -0.03, ry = 0.8), 0.016, pivot))
    }

    @Test
    fun theCapMovesTheModelTheWayItIsPushed() {
        // As the device reports each push (SixAxis), checked on a SpaceMouse by hand (owner, 2026-11-19).
        val origin = camera.pixelOf(camera.target)
        val right = camera.flown(SixAxis(tx = -0.5), 0.1, pivot).pixelOf(camera.target)
        assertTrue(right.x > origin.x + 1 && abs(right.y - origin.y) < 1e-6, "right moves the model right")
        val lifted = camera.flown(SixAxis(tz = 0.5), 0.1, pivot)
        val up = lifted.pixelOf(camera.target)
        assertTrue(up.y < origin.y - 1 && abs(up.x - origin.x) < 1e-6, "up moves the model up")
        val along = camera.target - lifted.target
        assertTrue(abs(along.x) < 1e-9 && abs(along.y) < 1e-9 && along.z > 0, "along the model's Z, however the view tilts: $along")
        assertTrue(camera.flown(SixAxis(ty = 0.5), 0.1, pivot).distance > camera.distance, "away zooms out")
        assertTrue(camera.flown(SixAxis(ty = -0.5), 0.1, pivot).distance < camera.distance, "towards zooms in")
        assertTrue(camera.flown(SixAxis(rz = -0.5), 0.1, pivot).yaw > camera.yaw, "clockwise turns the model clockwise")
        assertTrue(camera.flown(SixAxis(rx = -0.5), 0.1, pivot).pitch > camera.pitch, "towards the user tilts the top towards them")
    }

    @Test
    fun movingTheCameraGoesTheOtherWay() {
        val motion = SixAxis(0.3, -0.4, 0.5, 0.2, 0.0, -0.6)
        val forward = camera.flown(motion, 0.05, pivot)
        val back = camera.flown(motion, 0.05, pivot, Flight(mode = FlightMode.MOVES_CAMERA))
        val negated = camera.flown(SixAxis(-0.3, 0.4, -0.5, -0.2, 0.0, 0.6), 0.05, pivot)
        assertNear(negated, back)
        assertTrue(abs(forward.yaw - camera.yaw - (camera.yaw - back.yaw)) < 1e-12)
    }

    @Test
    fun eachAxisTurnsRoundOrOffAlone() {
        val motion = SixAxis(0.3, -0.4, 0.5, 0.2, 0.0, -0.6)
        MotionAxis.entries.filter { it != MotionAxis.RY }.forEach { axis ->
            val reversed = camera.flown(motion, 0.05, pivot, Flight(reversed = setOf(axis)))
            assertNear(camera.flown(motion.with(axis, -motion[axis]), 0.05, pivot), reversed)
            val off = camera.flown(motion, 0.05, pivot, Flight(off = setOf(axis)))
            assertNear(camera.flown(motion.with(axis, 0.0), 0.05, pivot), off)
        }
    }

    @Test
    fun theDominantAxisAloneCounts() {
        val motion = SixAxis(tx = 0.3, ty = 0.2, rz = -0.7, ry = 0.9)
        assertNear(camera.flown(SixAxis(rz = -0.7), 0.05, pivot), camera.flown(motion, 0.05, pivot, Flight(dominantOnly = true)))
    }

    @Test
    fun turningAndZoomingKeepThePivotWhereItIsOnTheScreen() {
        val before = camera.pixelOf(pivot)
        val moved = camera.flown(SixAxis(ty = 0.6, rx = -0.4, rz = 0.7), 0.2, pivot)
        val after = moved.pixelOf(pivot)
        assertTrue(abs(after.x - before.x) < 1e-6 && abs(after.y - before.y) < 1e-6, "$before became $after")
    }

    @Test
    fun theMotionGrowsWithTheTimeItIsHeld() {
        val turn = SixAxis(rz = 0.5)
        val short = camera.flown(turn, 0.01, pivot).yaw - camera.yaw
        val long = camera.flown(turn, 0.04, pivot).yaw - camera.yaw
        assertEquals(4.0, long / short, 1e-9)
        val zoom = SixAxis(ty = 0.5)
        // Exponential: twice the time, the factor squared, so two short frames make one long one.
        val twice = camera.flown(zoom, 0.02, pivot).flown(zoom, 0.02, pivot)
        assertNear(camera.flown(zoom, 0.04, pivot), twice)
    }

    /** What the view turns about moves as far across the screen however far it is, and wherever the camera's target was left. */
    @Test
    fun panningMovesThePivotAsFarAcrossTheScreenWhateverTheDistance() {
        val near = camera.flown(SixAxis(tx = 0.5), 0.1, pivot)
        val farCamera = camera.copy(distance = 1000.0)
        val farPivot = farCamera.eye + (pivot - camera.eye)
        val far = farCamera.flown(SixAxis(tx = 0.5), 0.1, farPivot)
        val nearShift = near.pixelOf(pivot).x - camera.pixelOf(pivot).x
        val farShift = far.pixelOf(farPivot).x - farCamera.pixelOf(farPivot).x
        assertEquals(nearShift, farShift, 1e-6)
        // The same view, its target left far behind: the same pan.
        val leftBehind = camera.copy(target = camera.eye - camera.facing * 900.0, distance = 900.0)
        val same = leftBehind.flown(SixAxis(tx = 0.5), 0.1, pivot)
        assertEquals(nearShift, same.pixelOf(pivot).x - leftBehind.pixelOf(pivot).x, 1e-6)
    }

    private fun assertNear(expected: Camera, actual: Camera) {
        val close = (expected.target - actual.target).length < 1e-9 && abs(expected.distance - actual.distance) < 1e-9 &&
            abs(expected.yaw - actual.yaw) < 1e-12 && abs(expected.pitch - actual.pitch) < 1e-12
        assertTrue(close, "expected $expected, was $actual")
    }
}
