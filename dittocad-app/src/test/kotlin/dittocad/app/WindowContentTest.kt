package dittocad.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the window shows of the sample model, driven as a user would, off-screen. */
@OptIn(ExperimentalTestApi::class)
class WindowContentTest {
    private fun session() = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun theWindowShowsTheDocumentTabFeaturesInEvaluationOrderAndWhyEachBodyIsCut() = runComposeUiTest {
        setContent { App(session()) }
        onNodeWithText(SampleModel.TITLE).assertExists()
        val rows = listOf("plate  ·  extrude", "block  ·  code", "through hole  ·  cut")
            .map { onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(rows.sorted(), rows, "the features are listed in evaluation order")
        onNodeWithText("cuts F1, F2/block").assertExists()
        onAllNodesWithText("overlaps").assertCountEquals(2)
        onNodeWithText("Model evaluated without problems").assertExists()
    }

    @Test
    fun theTitleBarSearchOpensTheCommandBox() = runComposeUiTest {
        val session = session()
        setContent { App(session) }
        onNodeWithText("Commands").performClick()
        assertTrue(session.commandBoxOpen)
        onNodeWithText("Frame all").assertExists()
    }
}
