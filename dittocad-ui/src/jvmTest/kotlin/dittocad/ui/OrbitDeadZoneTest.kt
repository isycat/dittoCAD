package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A drag on the model view turns it once the pointer has gone as far as a normal click-or-drag threshold, not a touch
 * screen's slop; and from there it turns only by what the pointer goes past it, starting from nothing, never jumping by
 * the way already travelled.
 */
@OptIn(ExperimentalTestApi::class)
class OrbitDeadZoneTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    // From the corner, off the model, so the press turns the view rather than taking a face.
    private fun ComposeUiTest.pressInCorner() {
        onNodeWithContentDescription("model view").performMouseInput {
            moveTo(Offset(width * 0.05f, height * 0.9f))
            press()
        }
        waitForIdle()
    }

    private fun ComposeUiTest.moveBy(dx: Float) {
        onNodeWithContentDescription("model view").performMouseInput { moveBy(Offset(dx, 0f), delayMillis = FRAME_MILLIS) }
        waitForIdle()
    }

    @Test
    fun theViewTurnsOnceThePointerGoesAsFarAsAClickMayWander() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val before = sample.view.camera.yaw
        pressInCorner()
        // Pixel by pixel, as a slow hand drags.
        repeat(MOST_A_CLICK_WANDERS) { moveBy(1f) }
        repeat(PAST) { moveBy(1f) }
        assertTrue(sample.view.camera.yaw != before, "the view turned once the pointer went ${MOST_A_CLICK_WANDERS + PAST} px")
        onNodeWithContentDescription("model view").performMouseInput { release() }
    }

    @Test
    fun theTurnStartsFromNothingAtTheEndOfTheDeadZone() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val before = sample.view.camera.yaw
        pressInCorner()
        var went = 0
        while (sample.view.camera.yaw == before && went < MOST_EVER) {
            moveBy(1f)
            went++
        }
        // The first frame it turns, it turns by at most the pixel that frame went, not by all the dead zone.
        val first = abs(sample.view.camera.yaw - before)
        assertTrue(went < MOST_EVER, "the view never turned")
        val worth = first / ORBIT_RATE_PER_PIXEL
        assertTrue(worth <= 1.5, "turned $worth px worth on crossing the dead zone of $went px")
        // And from there by each pixel the pointer goes.
        val at = sample.view.camera.yaw
        repeat(TEN) { moveBy(1f) }
        assertEquals(TEN * ORBIT_RATE_PER_PIXEL, abs(sample.view.camera.yaw - at), ORBIT_RATE_PER_PIXEL * 0.5, "a pixel a pixel's turn")
        onNodeWithContentDescription("model view").performMouseInput { release() }
    }

    /**
     * A drag that leaves the dead zone within one frame, as a quick hand or a busy frame does, turns only by the way it
     * went past the dead zone, not by all of it.
     */
    @Test
    fun aQuickDragTurnsOnlyByTheWayPastTheDeadZone() = uiTest {
        quickDrag(QUICK_EVENTS) { moveBy(Offset(QUICK_STEP, 0f), delayMillis = 1) }
    }

    /**
     * One report that leaves the dead zone, as a busy window gathers a drag's reports into one, turns only by the way
     * past the dead zone: before, it turned by all of it at once.
     */
    @Test
    fun oneReportAcrossTheDeadZoneTurnsOnlyByTheWayPastIt() = uiTest {
        quickDrag(1) { moveBy(Offset(QUICK_EVENTS * QUICK_STEP, 0f)) }
    }

    private fun ComposeUiTest.quickDrag(events: Int, move: androidx.compose.ui.test.MouseInjectionScope.() -> Unit) {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val before = sample.view.camera.yaw
        pressInCorner()
        onNodeWithContentDescription("model view").performMouseInput { repeat(events) { move() } }
        waitForIdle()
        val slop = with(density) { DRAG_SLOP.toPx() }
        val turned = abs(sample.view.camera.yaw - before) / ORBIT_RATE_PER_PIXEL
        val gone = QUICK_EVENTS * QUICK_STEP
        assertEquals((gone - slop).toDouble(), turned, 0.5, "turned by $turned px of $gone px, the dead zone $slop px")
        onNodeWithContentDescription("model view").performMouseInput { release() }
    }

    private companion object {
        const val QUICK_EVENTS = 10
        const val QUICK_STEP = 3f

        const val FRAME_MILLIS = 20L

        // A click's hand wanders a few pixels; a normal drag threshold is a handful.
        const val MOST_A_CLICK_WANDERS = 8
        const val PAST = 2
        const val MOST_EVER = 60
        const val TEN = 10
        const val ORBIT_RATE_PER_PIXEL = 0.008
    }
}
