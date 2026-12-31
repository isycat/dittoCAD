package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A gesture over a value's field that is not the field's own, as a drag, an orbit, a zoom or a scroll, never changes its
 * number (docs/ux-standards.md, "A gesture never changes a number it passes over").
 */
@OptIn(ExperimentalTestApi::class)
class GestureKeepsValueTest {
    private fun post() = Part().withParameter("t", "40 mm")
        .adding("post", ExtrudeFeature(ProfileDefinition.Circle("20 mm"), "t")).first

    @Test
    fun aDragAnOrbitAndAZoomOverAnOpenSizeKeepIt() = uiTest {
        val session = Session(post(), "post")
        session.view.select(Selection.Feature(session.part.features.single().id))
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:${SizeField.DISTANCE.label}").performClick()
        waitForIdle()
        val before = session.part
        fun field() = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))
        for (button in listOf(MouseButton.Primary, MouseButton.Secondary, MouseButton.Tertiary)) {
            field().performMouseInput {
                moveTo(center)
                press(button)
                repeat(STEPS) {
                    advanceEventTime(FRAME_MILLIS)
                    moveBy(Offset(STEP, STEP / 2))
                }
                release(button)
            }
            waitForIdle()
            assertEquals(before, session.part, "dragged from the field with $button")
            if (onAllNodesOpen() == 0) onNodeWithTag("$DRIVEN_SIZE:${SizeField.DISTANCE.label}").performClick()
            waitForIdle()
        }
        field().performMouseInput {
            moveTo(center)
            repeat(STEPS) { scroll(-1f) }
            exit()
        }
        waitForIdle()
        assertEquals(before, session.part, "the wheel turned over the field")
        field().performTouchInput {
            down(0, center)
            down(1, center + Offset(PINCH, 0f))
            repeat(STEPS) {
                advanceEventTime(FRAME_MILLIS)
                updatePointerBy(0, Offset(-STEP, 0f))
                updatePointerBy(1, Offset(STEP, 0f))
                move()
            }
            up(0)
            up(1)
        }
        waitForIdle()
        assertEquals(before, session.part, "pinched with a finger on the field")
    }

    private fun ComposeUiTest.onAllNodesOpen(): Int = onAllNodes(hasTestTag(SIZE_EDITOR)).fetchSemanticsNodes().size

    @Test
    fun aFingerScrollingOverAParametersSliderKeepsItsValueAndSidewaysSetsIt() = uiTest {
        val session = Session(post(), "range").also { it.view.select(Selection.Part(it.active)) }
        session.setParameterRange(ParameterScope.OfPart(session.active), "t", "0 mm", "100 mm")
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        fun box(): SemanticsNodeInteraction = onNodeWithTag("$NUMBER_FIELD:t", useUnmergedTree = true)
        fun written() = session.part.parameters.single { it.name == "t" }.expression
        box().performTouchInput { swipeAlong(Offset(width * 0.8f, height / 2f), Offset(STEP / 4, -STEP)) }
        waitForIdle()
        assertEquals("40 mm", written(), "a finger going up scrolls")
        box().performMouseInput {
            moveTo(Offset(width * 0.8f, height / 2f))
            press(MouseButton.Tertiary)
            repeat(STEPS) {
                advanceEventTime(FRAME_MILLIS)
                moveBy(Offset(-STEP, 0f))
            }
            release(MouseButton.Tertiary)
            exit()
        }
        waitForIdle()
        assertEquals("40 mm", written(), "the middle button's drag is not the slider's")
        box().performTouchInput {
            down(Offset(width * 0.2f, height / 2f))
            listOf(0.4f, 0.6f, 0.7f).forEach { across ->
                advanceEventTime(FRAME_MILLIS)
                moveTo(Offset(width * across, height / 2f))
            }
            advanceEventTime(FRAME_MILLIS)
            up()
        }
        waitForIdle()
        assertEquals("70 mm", written(), "a finger going across slides it to where it is, held at the mark there")
    }

    private fun androidx.compose.ui.test.TouchInjectionScope.swipeAlong(from: Offset, step: Offset) {
        down(from)
        repeat(STEPS) {
            advanceEventTime(FRAME_MILLIS)
            moveBy(step)
        }
        up()
    }

    private companion object {
        const val STEPS = 6
        const val STEP = 12f
        const val PINCH = 60f
        const val FRAME_MILLIS = 50L
    }
}
