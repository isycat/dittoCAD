package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A parameter's optional min and max (owner, 2026-11-30): opened from its name, each typed as any value is; with both,
 * its value is a slider inside its box, its detents spaced by the range's size.
 */
@OptIn(ExperimentalTestApi::class)
class ParameterRangeTest {
    private fun block() = Part().withParameter("t", "40 mm")
        .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "t")).first

    private val Session.t get() = part.parameters.single { it.name == "t" }

    @Test
    fun detentsAreSpacedByTheRangesSize() {
        assertEquals(5.0, detentStep(80.0), "80 wide: every 5")
        assertEquals(0.1, detentStep(1.0), 1e-12, "1 wide: every tenth")
        assertEquals(20.0, detentStep(300.0), "300 wide: every 20")
        assertEquals(1.0, detentStep(10.0), "10 wide: every 1")
    }

    @Test
    fun aDragStopsAtADetentNearItAndElseMovesInTenthsOfOne() {
        val slider = InBoxSlider(0.0, 80.0, 40.0, { it.toString() }, SliderDrag({}, {}, {}))
        assertEquals(40.0, slider.valueAt(0.5))
        assertEquals(40.0, slider.valueAt(40.6 / 80), "held at the detent it comes near")
        assertEquals(42.5, slider.valueAt(42.4 / 80), "between detents, a tenth of one at a time")
        assertEquals(80.0, slider.valueAt(1.4), "never past its most")
        assertEquals(0.0, slider.valueAt(-0.2), "nor below its least")
    }

    @Test
    fun aValueIsWrittenInFullToTheDetentsTenth() {
        assertEquals("12.5", writtenTo(12.5, 0.5))
        assertEquals("3", writtenTo(3.0, 1.0))
        assertEquals("-0.25", writtenTo(-0.25, 0.05))
        assertEquals("0.07", writtenTo(0.0712, 0.01))
        assertEquals("120", writtenTo(118.0, 20.0))
    }

    @Test
    fun withAMinAndAMaxAParametersValueIsDraggedAndTheDragIsOneEditUndoneWhole() {
        val session = Session(block(), "range")
        val scope = ParameterScope.OfPart(session.active)
        assertNull(session.parameterSlider(scope, session.t, session.valuesFor(scope)), "no slider without a range")
        session.setParameterRange(scope, "t", "10 mm", null)
        assertNull(session.parameterSlider(scope, session.t, session.valuesFor(scope)), "nor with a min alone")
        session.setParameterRange(scope, "t", "10 mm", "80 mm")
        assertEquals("10 mm" to "80 mm", session.t.min to session.t.max)
        val slider = assertNotNull(session.parameterSlider(scope, session.t, session.valuesFor(scope)))
        assertEquals(0.4285714, slider.fraction, 1e-6, "40 of 10 to 80")
        slider.dragging.begin()
        slider.dragging.drag(slider.written(slider.valueAt(0.25)))
        slider.dragging.drag(slider.written(slider.valueAt(0.5)))
        slider.dragging.end()
        assertEquals("45 mm", session.t.expression, "halfway, at a detent")
        session.undo()
        assertEquals("40 mm", session.t.expression, "the drag undone whole")
    }

    @Test
    fun aRangeReadsOtherParametersAndFollowsTheirRenaming() {
        val session = Session(block().withParameter("most", "90 mm"), "range")
        val scope = ParameterScope.OfPart(session.active)
        session.setParameterRange(scope, "t", "0 mm", "most")
        assertNotNull(session.parameterSlider(scope, session.t, session.valuesFor(scope)))
        session.renameParameter(scope, "most", "top")
        assertEquals("top", session.t.max, "its max reads the parameter by its new name")
    }

    @Test
    fun aClickOnTheNameOpensItsMinAndMaxAndADragAcrossItsBoxSetsIt() = uiTest {
        val session = Session(block(), "range").also { it.view.select(Selection.Part(it.active)) }
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$PARAMETER_RANGE:t").assertDoesNotExist()
        onNodeWithTag("$PARAMETER_NAME:t").performMouseInput { click(center) }
        waitForIdle()
        onNodeWithTag("$PARAMETER_RANGE:t").assertExists()
        listOf("Min" to "0", "Max" to "100").forEach { (field, written) ->
            onNodeWithTag("$NUMBER_FIELD:$field").performMouseInput { click(center) }
            onNodeWithTag("$NUMBER_FIELD:$field").performTextReplacement(written)
            onNodeWithTag("$NUMBER_FIELD:$field").performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
        }
        assertEquals("0 mm" to "100 mm", session.t.min to session.t.max, "a bare number taken as the parameter's length")
        onNodeWithTag("$NUMBER_FIELD:t").performMouseInput {
            moveTo(Offset(width * 0.1f, height / 2f))
            press()
            listOf(0.3f, 0.5f, 0.7f).forEach { across ->
                advanceEventTime(FRAME_MILLIS)
                moveTo(Offset(width * across, height / 2f))
            }
            advanceEventTime(FRAME_MILLIS)
            release()
        }
        waitForIdle()
        assertEquals("70 mm", session.t.expression, "dragged to 7 tenths of the way, at a detent")
    }

    private companion object {
        const val FRAME_MILLIS = 50L
    }
}
