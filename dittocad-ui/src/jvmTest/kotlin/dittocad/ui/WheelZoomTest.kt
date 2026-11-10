package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The wheel zooms the view a step a notch (owner report 270), counted in notches on every platform: the browser's
 * pixels are made notches by compose-lib's wheelNotches, the desktop's already are.
 */
@OptIn(ExperimentalTestApi::class)
class WheelZoomTest {
    @Test
    fun aNotchZoomsTheViewOneStep() = runComposeUiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        setContent { App(Workspace(session)) }
        val before = session.view.camera.distance
        onNodeWithContentDescription("model view").performMouseInput {
            moveTo(center + Offset(1f, 1f))
            scroll(1f, ScrollWheel.Vertical)
        }
        waitForIdle()
        assertEquals(before * exp(STEP), session.view.camera.distance, before * 1e-9, "one notch, one step out")
    }

    private companion object {
        // A notch zooms by this, as the viewport's own rate.
        const val STEP = 0.12
    }
}
