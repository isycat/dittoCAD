package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import dittocad.viewport.reframed
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 655: entering or leaving a part, an instance or not, never moves the view. The
 * model is drawn from the opened part's frame; the camera is re-expressed in it exactly, so every point stays on its
 * pixel however the part is placed and tilted, and its eye, target and up stay where they are in the world.
 */
class CameraFramesTest {
    private val camera = Camera(Vec3(10.0, -5.0, 3.0), 250.0, 0.7, 0.4)
    private val size = 800 to 600
    private val points = listOf(Vec3.ZERO, Vec3(40.0, 0.0, 0.0), Vec3(0.0, 30.0, 10.0), Vec3(-20.0, 15.0, -8.0))

    private fun assertSamePixels(before: Camera, after: Camera, shift: Transform) = points.forEach { point ->
        val was = before.project(point, size.first, size.second)!!.pixel
        val now = after.project(shift.point(point), size.first, size.second)!!.pixel
        assertEquals(was.x, now.x, 1e-6, "x of $point")
        assertEquals(was.y, now.y, 1e-6, "y of $point")
    }

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) < 1e-9, "$what: $expected, $actual")

    private val shifts = mapOf(
        "turned about the vertical and moved" to
            (Transform.rotation(Vec3.Z, 35 * PI / 180, Vec3(5.0, 7.0, 0.0)) after Transform.translation(Vec3(30.0, -12.0, 4.0))),
        "tilted off the vertical" to Transform.rotation(Vec3(1.0, 1.0, 0.0).normalized(), 50 * PI / 180, Vec3(3.0, 0.0, 2.0)),
        "upside down and moved" to (Transform.rotation(Vec3.X, PI) after Transform.translation(Vec3(-7.0, 2.0, 9.0))),
    )

    @Test
    fun aPartPlacedAnyWayOpensWithEveryPointOnItsPixel() = shifts.forEach { (how, shift) ->
        val opened = camera.reframed(shift)
        assertSamePixels(camera, opened, shift)
        // Eye, target and up are the same places and the same way in the world.
        assertNear(shift.point(camera.eye), opened.eye, "$how: eye")
        assertNear(shift.point(camera.target), opened.target, "$how: target")
        assertNear(shift.direction(camera.up), opened.up, "$how: up")
        // Out again, the camera it was.
        val back = opened.reframed(shift.inverse())
        assertNear(camera.eye, back.eye, "$how: eye back")
        assertNear(camera.up, back.up, "$how: up back")
        assertSamePixels(camera, back, Transform.IDENTITY)
    }

    @Test
    fun turningInsideATiltedPartStillTurnsAboutTheWorldsVertical() {
        val shift = shifts.getValue("tilted off the vertical")
        val opened = camera.reframed(shift)
        val world = camera.orbited(0.3, 0.0)
        val inside = opened.orbited(0.3, 0.0)
        assertSamePixels(world, inside, shift)
    }

    @Test
    fun noChangeOfFrameIsNoChange() {
        assertEquals(camera, camera.reframed(Transform.IDENTITY))
    }
}
