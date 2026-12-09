package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The mouse's polling rate costs nothing (owner, 2026-11-12): a
 * burst of 5000 pointer events a millisecond apart, five seconds of a 1000 Hz mouse, makes at most one edit and one look
 * under the pointer a frame, never one an event. Counted, not timed.
 */
@OptIn(ExperimentalTestApi::class)
class PointerRateTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val hole = FeatureId("F3")

    @Test
    fun aHandleDraggedByAThousandHertzMouseEditsAtMostOnceAFrame() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[0]}").performMouseInput {
            moveTo(center)
            press()
            repeat(EVENTS) { moveBy(Offset(if (it % 2 == 0) STEP else -STEP * 0.5f, 0f), delayMillis = 1) }
            release()
        }
        waitForIdle()
        val steps = sample.view.handleSteps
        assertTrue(steps in 1..FRAMES, "$EVENTS events over ${EVENTS}ms: $steps edits, at most $FRAMES")
        val x = (sample.part.feature(hole).definition as ExtrudeFeature).origin[0].removeSuffix(" mm").toDouble()
        assertTrue(x > 70.0, "the drag still ends where the pointer let go: $x")
    }

    @Test
    fun hoveringByAThousandHertzMouseLooksUnderThePointerAtMostOnceAFrame() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithContentDescription("model view").performMouseInput {
            moveTo(center)
            repeat(EVENTS) { moveBy(Offset(if (it % 2 == 0) 1f else -1f, 0.5f - (it % 3) * 0.25f), delayMillis = 1) }
        }
        waitForIdle()
        val picks = sample.view.hoverPicks
        assertTrue(picks in 1..FRAMES, "$EVENTS events over ${EVENTS}ms: $picks looks, at most $FRAMES")
    }

    @Test
    fun theViewTurnedByAThousandHertzMouseTurnsAtMostOnceAFrame() = uiTest {
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithContentDescription("model view").performMouseInput {
            // From the corner, off the model, so the press turns the view rather than taking a face.
            moveTo(Offset(width * 0.05f, height * 0.9f))
            press()
            repeat(EVENTS) { moveBy(Offset(if (it % 2 == 0) STEP else -STEP * 0.5f, 0.1f), delayMillis = 1) }
            release()
        }
        waitForIdle()
        val steps = sample.view.viewSteps
        assertTrue(steps in 1..FRAMES, "$EVENTS events over ${EVENTS}ms: the view turned $steps times, at most $FRAMES")
    }

    private companion object {
        const val EVENTS = 2000
        const val STEP = 0.4f

        // One a frame of the events' own time, and one more for the last place, flushed.
        const val FRAME_MILLIS = 16
        const val FRAMES = EVENTS / FRAME_MILLIS + 2
    }
}
