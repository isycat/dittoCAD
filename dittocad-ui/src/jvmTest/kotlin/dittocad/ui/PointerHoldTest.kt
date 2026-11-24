package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A press held still is told apart from one dragged by the pointer's own events, not by the frame that hands their
 * moves on: a drag past the touch slop is never held still, whatever its handler asks or however long the next frame
 * takes. Left to the handler, which learns of the drag only in the frame, a press dragged on a slow machine (the
 * install's AOT training run) counted as held still before its moves were handed, the viewport listed what was under
 * it, and the list took the rest of the drag: "a drag did not turn the view".
 */
@OptIn(ExperimentalTestApi::class)
class PointerHoldTest {
    @Test
    fun aPressDraggedPastTheSlopIsNeverHeldStillWhileItsMovesWaitForAFrame() = uiTest {
        val kinds = mutableListOf<StepKind>()
        setContent {
            Box(Modifier.size(200.dp).testTag(AREA).pointerSteps(Unit, holdMillis = { HOLD }) { kinds += it.kind })
        }
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithTag(AREA).performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(60f, 0f))
        }
        // Well past the hold, the handler still asking for one: the press was dragged, so it is not held still.
        mainClock.advanceTimeBy(HOLD * 3)
        assertTrue(StepKind.DRAGGED in kinds, "the drag was told apart as it came: $kinds")
        assertFalse(StepKind.HELD_STILL in kinds, "a dragged press counted as held still: $kinds")
        mainClock.autoAdvance = true
        onNodeWithTag(AREA).performMouseInput { release() }
        waitForIdle()
        assertEquals(StepKind.RELEASE, kinds.last())
    }

    /** A press held still where it went down counts as held still once the hold has passed, moves or no frame. */
    @Test
    fun aPressHeldStillCountsAsHeldOnceTheHoldHasPassed() = uiTest {
        val kinds = mutableListOf<StepKind>()
        setContent {
            Box(Modifier.size(200.dp).testTag(AREA).pointerSteps(Unit, holdMillis = { HOLD }) { kinds += it.kind })
        }
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithTag(AREA).performMouseInput {
            moveTo(center)
            press()
        }
        mainClock.advanceTimeBy(HOLD * 3)
        assertTrue(StepKind.HELD_STILL in kinds, "held still: $kinds")
        mainClock.autoAdvance = true
        onNodeWithTag(AREA).performMouseInput { release() }
        waitForIdle()
    }

    private companion object {
        const val AREA = "area"
        const val HOLD = 400L
    }
}
