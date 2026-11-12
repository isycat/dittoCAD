package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * In the elements panel a Shift-click picks every row drawn from the anchor, the row last clicked without Shift, to the
 * one clicked, as in any file list; Ctrl toggles one row and moves the anchor; rows in folded elements are not in a range
 * (report 349).
 */
@OptIn(ExperimentalTestApi::class)
class RowRangeTest {
    private val boss = Selection.Element(ElementId("E1"))
    private val plate = Selection.Feature(FeatureId("F1"))
    private val disc = Selection.Feature(FeatureId("F2"))
    private val bore = Selection.Feature(FeatureId("F3"))
    private val slots = Selection.Feature(FeatureId("F4"))

    private fun ComposeUiTest.click(tag: String, name: String, held: List<Key> = emptyList()) {
        onNode(hasTestTag(tag) and hasText(name, substring = true)).performMultiModalInput {
            held.forEach { key { keyDown(it) } }
            mouse { click() }
            held.forEach { key { keyUp(it) } }
        }
        waitForIdle()
    }

    @Test
    fun shiftPicksTheDrawnRangeFromTheAnchorAndCtrlTogglesOne() = runComposeUiTest {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        setContent { App(Workspace(bracket)) }
        // Folded, the boss's disc and bore are not drawn, so not in the range.
        click(ELEMENT_ROW, "boss")
        click(VOLUME_ROW, "slots", listOf(Key.ShiftLeft))
        assertEquals(Selection.Rows(listOf(boss, plate, slots)), bracket.view.selection)
        // The anchor stays: a second Shift-click picks a new range from it in place of the last.
        click(VOLUME_ROW, "plate", listOf(Key.ShiftLeft))
        assertEquals(Selection.Rows(listOf(boss, plate)), bracket.view.selection)
        // Ctrl adds one row, and the next range starts from it.
        click(VOLUME_ROW, "slots", listOf(Key.CtrlLeft))
        assertEquals(Selection.Rows(listOf(boss, plate, slots)), bracket.view.selection)
        click(VOLUME_ROW, "plate", listOf(Key.ShiftLeft))
        assertEquals(Selection.Rows(listOf(plate, slots)), bracket.view.selection)
        // Opened, the boss's rows are drawn and in the range, upwards as well as down.
        onNode(hasContentDescription("Unfold")).performClick()
        waitForIdle()
        click(VOLUME_ROW, "plate")
        click(VOLUME_ROW, "disc", listOf(Key.ShiftLeft))
        assertEquals(Selection.Rows(listOf(disc, bore, plate)), bracket.view.selection)
        // Ctrl with Shift adds the range to what is picked.
        click(VOLUME_ROW, "disc")
        click(VOLUME_ROW, "slots", listOf(Key.CtrlLeft))
        click(VOLUME_ROW, "plate", listOf(Key.CtrlLeft, Key.ShiftLeft))
        assertEquals(Selection.Rows(listOf(disc, plate, slots)), bracket.view.selection)
    }
}
