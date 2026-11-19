package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A label is never cut short, in the settings and the inspector alike (docs/ux-standards.md, "A label is never cut
 * short"): it takes the room its value leaves and wraps where it must. A value's box is as wide as its value needs and
 * stands at its row's end (docs/ux-standards.md, "A value stands at its row's end").
 */
@OptIn(ExperimentalTestApi::class)
class LabelsWholeTest {
    @Test
    fun noLabelOfTheSettingsIsCutShort() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { Column(Modifier.width(SETTINGS)) { SettingsPage(workspace) } } }
        SettingsSection.entries.forEach { section ->
            onAllNodesWithText(section.title)[0].performClick()
            waitForIdle()
            assertEquals(emptyList(), cutShort(), "cut short in ${section.title}")
        }
    }

    @Test
    fun noLabelOfTheDocumentsInspectorIsCutShortAndItsValuesStandAtTheEnd() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
        setContent { DittoTheme { Column(Modifier.width(PANEL).testTag(INSPECTOR)) { InspectorContent(session) } } }
        waitForIdle()
        assertEquals(emptyList(), cutShort())
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].joinToString() }
        assertTrue(OVERLAP_THRESHOLD in texts, "the document's rows shown: $texts")
        val panel = onNodeWithTag(INSPECTOR).getUnclippedBoundsInRoot()
        val box = onNodeWithTag("$NUMBER_FIELD:$OVERLAP_THRESHOLD").getUnclippedBoundsInRoot()
        assertEquals((panel.right - INSET).value, box.right.value, 1f, "the value stands at the row's end")
        val decimals = onNodeWithContentDescription("More decimals").getUnclippedBoundsInRoot()
        assertEquals(box.right.value, decimals.right.value, 1f, "the decimals stand at the end with it")
        assertTrue(box.right - box.left <= VALUE_MOST, "the value's box is no wider than its value needs: ${box.right - box.left}")
    }

    @Test
    fun inTheWindowTheDocumentsRowsShowInTheInspectorKeptForNothingPicked() = uiTest {
        // As the exe check labels-whole finds them: under the inspector's panel, kept for nothing picked by its setting.
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        workspace.panels.inspectorAlways(true)
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
        setContent { App(workspace) }
        waitForIdle()
        onNode(
            hasTestTag("$NUMBER_FIELD:$OVERLAP_THRESHOLD") and hasAnyAncestor(hasTestTag("${dittocad.ui.PANEL}:${Panel.INSPECTOR.title}")),
        )
            .assertExists()
    }

    @Test
    fun noLabelOfAPartsInspectorIsCutShort() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        setContent { DittoTheme { Column(Modifier.width(PANEL)) { InspectorContent(session) } } }
        waitForIdle()
        assertEquals(emptyList(), cutShort())
    }

    /** Every text laid out on screen that is cut short: ellipsized, or running past the room it was given. */
    private fun ComposeUiTest.cutShort(): List<String> = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult))
        .fetchSemanticsNodes().filter { node -> layoutsOf(node).any { it.cut() } }.map { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty()
        }

    private fun layoutsOf(node: SemanticsNode): List<TextLayoutResult> = mutableListOf<TextLayoutResult>().also {
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(it)
    }

    // Ellipsized, or a line running past the width the text was given.
    private fun TextLayoutResult.cut() = (0 until lineCount).any { isLineEllipsized(it) || getLineRight(it) > size.width + 1 }

    private companion object {
        const val INSPECTOR = "inspector"
        val PANEL = 300.dp

        // How far in from the inspector's sides its rows stand.
        val INSET = 14.dp
        val SETTINGS = 900.dp
    }
}
