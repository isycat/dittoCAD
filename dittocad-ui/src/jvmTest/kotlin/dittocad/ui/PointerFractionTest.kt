package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The part of a pixel the window's events round away, as the system's cursor gives it ([PointerFraction]), reaches the
 * view: a drag whose events stand on whole points still turns the view by the cursor's own pixels.
 */
@OptIn(ExperimentalTestApi::class)
class PointerFractionTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    @AfterTest
    fun noFractionLeft() {
        PointerFraction.now = Offset.Zero
    }

    @Test
    fun theCursorsPartOfAPixelTurnsTheView() = uiTest {
        setContent { App(Workspace(sample)) }
        val view = onNodeWithContentDescription("model view")
        view.performMouseInput {
            moveTo(Offset(width * 0.05f, height * 0.9f))
            press()
            moveBy(Offset(PAST_DEAD_ZONE, 0f))
        }
        waitForIdle()
        // Moves of a whole point, each with the cursor half a pixel short of where its event says.
        val before = sample.view.camera.yaw
        PointerFraction.now = Offset(-HALF, 0f)
        view.performMouseInput { moveBy(Offset(1f, 0f), delayMillis = FRAME_MILLIS) }
        PointerFraction.now = Offset.Zero
        waitForIdle()
        assertEquals(HALF * ORBIT_RATE_PER_PIXEL, abs(sample.view.camera.yaw - before), 1e-6, "half a pixel's turn, not a whole one")
        // The next move, with nothing rounded away, makes up the rest: the drag goes as far as the pointer, never further.
        view.performMouseInput { moveBy(Offset(1f, 0f), delayMillis = FRAME_MILLIS) }
        waitForIdle()
        assertEquals(2 * ORBIT_RATE_PER_PIXEL, abs(sample.view.camera.yaw - before), 1e-6, "two pixels in all")
        view.performMouseInput { release() }
    }

    private companion object {
        const val PAST_DEAD_ZONE = 20f
        const val HALF = 0.5f
        const val FRAME_MILLIS = 20L
        const val ORBIT_RATE_PER_PIXEL = 0.008
    }
}
