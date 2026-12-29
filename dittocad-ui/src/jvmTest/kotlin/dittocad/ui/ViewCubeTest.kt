package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The shared view cube turning dittoCAD's camera, which never rolls, and the camera's own turns to a view. */
@OptIn(ExperimentalTestApi::class)
class ViewCubeTest {
    private val front = Camera(Vec3.ZERO, 100.0, 0.0, 0.0).turnedTo(StandardView.FRONT.direction)

    @Test
    fun theTopAndBottomKeepTheTurnToTheNearestQuarter() {
        // Looking from above the right, a little towards the back: the right side comes to the bottom of the screen.
        val seen = Camera(Vec3.ZERO, 100.0, yaw = 0.3, pitch = 0.6)
        val above = seen.turnedTo(Vec3.Z)
        assertEquals(0.0, above.yaw)
        assertEquals(1.0, above.up dot Vec3(-1.0, 0.0, 0.0), 1e-12, "+X at the bottom, so -X is up")
        assertTrue((seen.up dot above.up) > 0, "the screen's up turns the least way")
        assertEquals(PI / 2, seen.copy(yaw = 2.0).turnedTo(Vec3.Z).yaw, "the nearest quarter to 2 radians")
        assertEquals(0.0, Camera(Vec3.ZERO, 100.0, yaw = 0.3, pitch = -0.6).turnedTo(-Vec3.Z).yaw, "from below as from above")
        assertEquals(-PI / 2, front.turnedTo(Vec3.Z).yaw, "from the front, the front stays at the bottom")
    }

    @Test
    fun aTurnOfTheCubesIsTheCamerasOwn() {
        for (yaw in listOf(-3.0, -0.9, 0.0, 1.2, 2.9)) {
            for (pitch in listOf(-PI / 2, -0.7, 0.0, 0.55, PI / 2)) {
                val seen = Camera(Vec3.ZERO, 100.0, yaw, pitch)
                val again = Camera(Vec3.ZERO, 100.0, 0.4, 0.2).turnedAs(seen.facing, seen.right)
                assertEquals(yaw, again.yaw, 1e-12, "yaw at $yaw, $pitch")
                assertEquals(pitch, again.pitch, 1e-12, "pitch at $yaw, $pitch")
            }
        }
        assertEquals(front, front.orbited(0.4, 0.3).turnedAs(front.facing, front.right), "a face's view exactly")
        assertTrue(front.turnedAs(front.facing, front.right).orthographic, "and parallel, as a face's view is")
        assertTrue(!front.turnedAs(front.orbited(0.1, 0.1).facing, front.orbited(0.1, 0.1).right).orthographic)
    }

    /** A press on a face turns to it exactly, once more to the one behind, from any part's frame; its arrows turn a quarter. */
    @Test
    fun aPressTurnsTheViewAndAnArrowAQuarter() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val view = checkNotNull(workspace.front).view
        setContent { DittoScreen(workspace) }
        view.worldCamera = view.worldCamera.turnedTo(StandardView.FRONT.direction)
        waitForIdle()
        val cube = onNodeWithTag(VIEW_CUBE)
        cube.performMouseInput { click(center) }
        waitForIdle()
        assertEquals(StandardView.BACK.direction, view.worldCamera.facing.rounded(), "the front again is the back")
        assertTrue(view.camera.turnedToFace && view.camera.orthographic)
        view.worldCamera = view.worldCamera.turnedTo(StandardView.TOP.direction)
        waitForIdle()
        val before = view.worldCamera
        cube.performMouseInput { click(arcPoint(width.toFloat(), height.toFloat(), degrees = 60.0)) }
        waitForIdle()
        assertNotEquals(before.yaw, view.worldCamera.yaw)
        assertEquals(0.0, before.right dot view.worldCamera.right, 1e-9, "a quarter round")
        assertEquals(1.0, view.worldCamera.facing.z, 1e-12, "still from the top")
    }

    private fun Vec3.rounded() = Vec3(kotlin.math.round(x) + 0.0, kotlin.math.round(y) + 0.0, kotlin.math.round(z) + 0.0)
}

/** The point of the turn arrows' arc [degrees] round from the right, on a cube drawn [width] by [height]. */
private fun arcPoint(width: Float, height: Float, degrees: Double): Offset {
    val radians = degrees * PI / 180
    val radius = minOf(width, height) / 2 * 0.78f
    return Offset(width / 2 + radius * cos(radians).toFloat(), height / 2 - radius * sin(radians).toFloat())
}
