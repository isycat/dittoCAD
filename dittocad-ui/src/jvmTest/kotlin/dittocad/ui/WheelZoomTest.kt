package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals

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

    private companion object {
        // A notch zooms by this, as the viewport's own rate.
        const val STEP = 0.12
    }
}
