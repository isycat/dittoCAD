package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The elements are searched from a box over their rows, opened by Ctrl+F: a row is found by its name, listed with the
 * rows it stands in, open, whatever is folded; nothing of the model or of the folds changes (docs/ux-standards.md,
 * "Settings and elements are searched").
 */
@OptIn(ExperimentalTestApi::class)
class ElementsSearchTest {
    private fun block(x: String) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf(x, "0 mm", "0 mm"))

    @Test
    fun aRowIsFoundByNameWithTheRowsItStandsInOpen() = uiTest {
        val (one, left) = Part().addingElement("left")
        val (two, right) = one.addingElement("right")
        val part = two.adding("plate", block("0 mm"), element = left).first.adding("block", block("25 mm"), element = right).first
            .adding("loose", block("50 mm")).first
        val session = Session(part, "search")
        val workspace = Workspace(session)
        val document = session.document
        setContent { DittoTheme { Box(Modifier.size(400.dp, 600.dp)) { ElementsContent(session) } } }
        onAllNodesWithText("plate").assertCountEquals(0)
        assertTrue(workspace.runKeys("Ctrl+F"), "Ctrl+F searches the elements")
        waitForIdle()
        onNodeWithTag(ELEMENTS_SEARCH).assertIsFocused()
        onNodeWithTag(ELEMENTS_SEARCH).performTextInput("PLA")
        waitForIdle()
        onAllNodesWithText("plate").assertCountEquals(1)
        onAllNodesWithText("left").assertCountEquals(1)
        listOf("right", "block", "loose").forEach { onAllNodesWithText(it).assertCountEquals(0) }
        assertEquals(document, session.document, "the model is as it was")
        assertTrue(session.view.folds.opened.isEmpty(), "and nothing is opened by the search")
        onNodeWithTag(ELEMENTS_SEARCH).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onAllNodesWithText("loose").assertCountEquals(1)
        onAllNodesWithText("plate").assertCountEquals(0)
        onNodeWithTag(ELEMENTS_SEARCH).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertNull(session.view.folds.search, "empty, Escape puts the search away")
        onAllNodesWithTag(ELEMENTS_SEARCH).assertCountEquals(0)
    }

    @Test
    fun eachRowFoundKeepsEveryRowItStandsIn() {
        val rows = listOf("a" to 0, "b" to 1, "c" to 2, "d" to 1, "e" to 0, "f" to 1)
        val kept = keptWithParents(rows, { it.second }) { it.first == "c" || it.first == "f" }.map { it.first }
        assertEquals(listOf("a", "b", "c", "e", "f"), kept)
    }
}
