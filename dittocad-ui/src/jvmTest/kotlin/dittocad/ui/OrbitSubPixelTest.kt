package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pointer's positions reach the view as the window gives them, fractions of a pixel included: a turn by a quarter
 * pixel at a time turns the view a quarter pixel's worth each time, never rounded to whole pixels on the way.
 */
@OptIn(ExperimentalTestApi::class)
class OrbitSubPixelTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun aQuarterPixelTurnsTheViewAQuarterPixelsWorth() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val view = onNodeWithContentDescription("model view")
        view.performMouseInput {
            moveTo(Offset(width * 0.05f, height * 0.9f))
            press()
            // Out of the dead zone first.
            moveBy(Offset(DEAD_ZONE_PAST, 0f))
        }
        waitForIdle()
        repeat(QUARTERS) {
            val before = sample.view.camera.yaw
            view.performMouseInput { moveBy(Offset(QUARTER, 0f), delayMillis = FRAME_MILLIS) }
            waitForIdle()
            assertEquals(QUARTER * ORBIT_RATE_PER_PIXEL, abs(sample.view.camera.yaw - before), 1e-9, "a quarter pixel's turn, step $it")
        }
        view.performMouseInput { release() }
    }

    private companion object {
        const val DEAD_ZONE_PAST = 20f
        const val QUARTER = 0.25f
        const val QUARTERS = 8
        const val FRAME_MILLIS = 20L
        const val ORBIT_RATE_PER_PIXEL = 0.008
    }
}
