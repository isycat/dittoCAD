package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals

/** The arrow keys step through the elements panel's rows as they are drawn (report 343, the standard-UX audit). */
@OptIn(ExperimentalTestApi::class)
class RowStepsTest {
    @Test
    fun downAndUpStepThroughTheRowsAsTheyStandAndStopAtTheEnds() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        val window = onNodeWithTag(APP_ROOT)
        fun press(key: Key) {
            window.performKeyInput { pressKey(key) }
            waitForIdle()
        }
        // The boss stands folded first, then the plate and the slots.
        assertEquals(Selection.Element(ElementId("E1")), bracket.listed(null).first())
        bracket.view.select(Selection.Element(ElementId("E1")))
        waitForIdle()
        press(Key.DirectionDown)
        val second = bracket.view.selection
        press(Key.DirectionDown)
        val third = bracket.view.selection
        assertEquals(bracket.listed(null).drop(1), listOf(second, third), "the plate's row, then the slots'")
        press(Key.DirectionDown)
        assertEquals(third, bracket.view.selection, "the last row stays picked")
        press(Key.DirectionUp)
        press(Key.DirectionUp)
        press(Key.DirectionUp)
        assertEquals(Selection.Part(bracket.active), bracket.view.selection, "up past the boss, the part's own row")
    }

    @Test
    fun rightOpensARowAndGoesIntoItAndLeftGoesOutAndFoldsIt() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        val boss = ElementId("E1")
        fun press(key: Key): Pair<Selection, Boolean> {
            onNodeWithTag(APP_ROOT).performKeyInput { pressKey(key) }
            waitForIdle()
            return bracket.view.selection to (bracket.view.folds.opened[boss] == true)
        }
        // From the row's own click, as a person gets there.
        onNode(hasTestTag(ELEMENT_ROW) and hasText("boss", substring = true)).performClick()
        waitForIdle()
        val element = Selection.Element(boss)
        assertEquals(element to true, press(Key.DirectionRight), "opened")
        val disc = Selection.Feature(FeatureId("F2"))
        assertEquals(disc to true, press(Key.DirectionRight), "into it")
        assertEquals(disc to true, press(Key.DirectionRight), "nothing in the disc")
        assertEquals(element to true, press(Key.DirectionLeft), "out to the row holding it")
        assertEquals(element to false, press(Key.DirectionLeft), "folded")
        assertEquals(Selection.Part(bracket.active) to false, press(Key.DirectionLeft), "and out to the part")
    }
}
