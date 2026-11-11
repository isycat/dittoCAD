package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.ElementId
import kotlin.test.Test
import kotlin.test.assertEquals

/** The arrow keys step through the elements panel's rows as they are drawn (report 343, the standard-UX audit). */
@OptIn(ExperimentalTestApi::class)
class RowStepsTest {
    @Test
    fun downAndUpStepThroughTheRowsAsTheyStandAndStopAtTheEnds() = runComposeUiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val bracket = checkNotNull(workspace.front)
        setContent { App(workspace) }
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
}
