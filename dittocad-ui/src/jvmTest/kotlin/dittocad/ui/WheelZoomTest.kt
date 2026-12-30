package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.viewport.Picking
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The wheel zooms the view a step a notch (regression case 270), counted in notches on every platform: the browser's
 * pixels are made notches by compose-lib's wheelNotches, the desktop's already are.
 */
@OptIn(ExperimentalTestApi::class)
class WheelZoomTest {
    @Test
    fun aNotchZoomsTheViewOneStep() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        val before = session.view.camera
        onNodeWithContentDescription("model view").performMouseInput {
            moveTo(center)
            scroll(1f, ScrollWheel.Vertical)
        }
        waitForIdle()
        // Away from what is under the pointer, at the middle of the view, which the view then looks at.
        val after = session.view.camera
        val was = before.eye.distanceTo(after.target)
        assertEquals(was * exp(STEP), after.distance, was * 1e-6, "one notch, one step out")
    }

    /**
     * A notch zooms the view and has it look at what is then at its middle as one change of the camera: zooming, then
     * looking, changed it twice a frame, and the pointer-rate check counted more camera changes than frames.
     */
    @Test
    fun aNotchChangesTheCameraOnce() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithContentDescription("model view").performMouseInput { moveTo(center) }
        waitForIdle()
        val before = session.view.cameraChanges
        onNodeWithContentDescription("model view").performMouseInput { scroll(1f, ScrollWheel.Vertical) }
        waitForIdle()
        assertEquals(1L, session.view.cameraChanges - before, "camera changes for one notch")
    }

    /** What is under the pointer stays under it, off the middle of the view as well, zoomed in and out. */
    @Test
    fun whatIsUnderThePointerStaysThere() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        fun shown(point: Vec3) = checkNotNull(session.view.camera.project(point, size.width, size.height)).pixel
        val aim = Aim(session.view.shown, Picking(session.view.shown), session.view.camera, size.width to size.height, SNAP)
        // The place on the model furthest from the middle of the view, of a few across it.
        val (from, under) = (1 until PLACES).flatMap { i ->
            (1 until PLACES).map { j ->
                Offset(
                    size.width * i / PLACES.toFloat(),
                    size.height * j / PLACES.toFloat(),
                )
            }
        }
            .mapNotNull { place -> session.viewPointAt(aim, place) { null }?.let { place to it } }
            .maxBy { (place, _) -> (place - Offset(size.width / 2f, size.height / 2f)).getDistance() }
        val at = shown(under)
        assertTrue((from - Offset(size.width / 2f, size.height / 2f)).getDistance() > OFF_MIDDLE, "away from the middle: $from")
        listOf(-1f, -1f, 1f).forEach { notch ->
            view.performMouseInput {
                moveTo(Offset(at.x.toFloat(), at.y.toFloat()))
                scroll(notch, ScrollWheel.Vertical)
            }
            waitForIdle()
            assertEquals(0.0, (shown(under) - at).length, 0.5, "pixels it moved by for a notch of $notch")
        }
    }

    /** The middle button's drag moves the view, with what was under it, and never turns it. */
    @Test
    fun aMiddleDragMovesTheViewAndNeverTurnsIt() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val before = session.view.camera
        onNodeWithContentDescription("model view").performMouseInput {
            moveTo(center)
            press(MouseButton.Tertiary)
            repeat(4) {
                advanceEventTime(16)
                moveBy(Offset(20f, 10f))
            }
            release(MouseButton.Tertiary)
        }
        waitForIdle()
        val after = session.view.camera
        assertEquals(0.0, (after.facing - before.facing).length, 1e-9, "it looks the same way")
        assertTrue((after.eye - before.eye) dot before.right < 0, "dragged right, the view goes left")
        assertTrue((after.eye - before.eye) dot before.up > 0, "dragged down, the view goes up")
    }

    private companion object {
        // A notch zooms by this, as the viewport's own rate.
        const val STEP = 0.12
        const val SNAP = 10f
        const val PLACES = 12
        const val OFF_MIDDLE = 60f
    }
}
