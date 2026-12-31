package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import com.isycat.compose.ditto.RangeLook
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A parameter's optional min and max: opened from the button beside it, each typed as any value is; with both,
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
    fun aDragStopsAtTheEndThereIsAndOnlyAMinBelowAMaxFillsTheField() {
        val session = Session(block(), "range")
        val scope = ParameterScope.OfPart(session.active)
        fun limits() = parameterLimits(session.t, session.valuesFor(scope))
        assertNull(limits(), "nothing to fill without a range")
        session.setParameterRange(scope, "t", "10 mm", null)
        assertEquals(10.0 to Double.POSITIVE_INFINITY, limits()?.let { it.min to it.max }, "a min alone holds a drag")
        assertEquals(false, limits()?.fills, "and fills nothing")
        session.setParameterRange(scope, "t", "10 mm", "80 mm")
        assertEquals("10 mm" to "80 mm", session.t.min to session.t.max)
        assertEquals(10.0 to 80.0, limits()?.let { it.min to it.max })
        assertEquals(true, limits()?.fills)
        session.setParameterRange(scope, "t", "80 mm", "10 mm")
        assertNull(limits(), "nothing with the two turned round")
    }

    @Test
    fun theRangeButtonSaysWhetherOneIsSetAndTheValuePastIt() {
        val session = Session(block(), "range")
        val scope = ParameterScope.OfPart(session.active)
        fun look() = rangeLook(session.t, session.valuesFor(scope))
        assertEquals(RangeLook.None, look())
        session.setParameterRange(scope, "t", null, "80 mm")
        assertEquals(RangeLook.Set, look(), "a max alone")
        session.setParameterRange(scope, "t", "50 mm", null)
        assertEquals(RangeLook.Past, look(), "40 is below 50")
        session.setParameterRange(scope, "t", "80 mm", "10 mm")
        assertEquals(RangeLook.Set, look(), "turned round, it is still set")
    }

    @Test
    fun aRangeReadsOtherParametersAndFollowsTheirRenaming() {
        val session = Session(block().withParameter("most", "90 mm"), "range")
        val scope = ParameterScope.OfPart(session.active)
        session.setParameterRange(scope, "t", "0 mm", "most")
        assertNotNull(parameterLimits(session.t, session.valuesFor(scope)))
        session.renameParameter(scope, "most", "top")
        assertEquals("top", session.t.max, "its max reads the parameter by its new name")
    }

    @Test
    fun itsRangeButtonOpensItsMinAndMaxAndADragAcrossItsBoxSetsIt() = uiTest {
        val session = Session(block(), "range").also { it.view.select(Selection.Part(it.active)) }
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$PARAMETER_ROW:t").performMouseInput { click(onName) }
        waitForIdle()
        onNodeWithTag("$NUMBER_FIELD:min").assertDoesNotExist()
        onNodeWithContentDescription("Range of t").performClick()
        waitForIdle()
        // The least starts under the value, and the most ends with it or at the row's end.
        val value = onNodeWithTag("$NUMBER_FIELD:t", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(value.left, onNodeWithTag("$NUMBER_FIELD:min", useUnmergedTree = true).getBoundsInRoot().left, "one left edge")
        listOf("min" to "0", "max" to "100").forEach { (field, written) ->
            numberField(field).performTextReplacement(written)
            numberField(field).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
        }
        assertEquals("0 mm" to "100 mm", session.t.min to session.t.max, "a bare number taken as the parameter's length")
        onNodeWithTag("$NUMBER_FIELD:t", useUnmergedTree = true).performMouseInput {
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
        val dragged = session.t.expression
        assertEquals(DRAGGED, dragged.removeSuffix(" mm").toDouble(), 2.0, "to where the pointer is, of its range")
        session.undo()
        assertEquals("40 mm", session.t.expression, "the drag undone whole")
    }

    private companion object {
        // From 40, six tenths of the 100 it runs over.
        const val DRAGGED = 71.0
        const val FRAME_MILLIS = 50L
    }
}
