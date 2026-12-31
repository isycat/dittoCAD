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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A label is never cut short in the settings (docs/ux-standards.md, "A label is never cut short"), and in the inspector
 * it keeps one line, with a tooltip where its column is too narrow for it: it takes the column its rows share. A value's box takes the rest and
 * stands at its row's end (docs/ux-standards.md, "A value stands at its row's end").
 */
@OptIn(ExperimentalTestApi::class)
class LabelsWholeTest {
    @Test
    fun noLabelOfTheSettingsIsCutShort() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { Column(Modifier.width(SETTINGS)) { PreferencesPages(workspace) } } }
        SettingsPages.entries.forEach { section ->
            onAllNodesWithText(section.title)[0].performClick()
            waitForIdle()
            assertEquals(emptyList(), cutShort(), "cut short in ${section.title}")
        }
    }

    @Test
    fun theDocumentsValuesStandAtTheirRowsEnd() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
        setContent { DittoTheme { Column(Modifier.width(PANEL).testTag(INSPECTOR)) { InspectorContent(session) } } }
        waitForIdle()
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].joinToString() }
        assertTrue(OVERLAP_THRESHOLD in texts, "the document's rows shown: $texts")
        val panel = onNodeWithTag(INSPECTOR).getUnclippedBoundsInRoot()
        val box = onNodeWithTag("$NUMBER_FIELD:$OVERLAP_THRESHOLD").getUnclippedBoundsInRoot()
        assertEquals((panel.right - INSET).value, box.right.value, 1f, "the value stands at the row's end")
    }

    @Test
    fun inTheWindowTheDocumentsRowsShowInTheInspectorKeptForNothingPicked() = uiTest {
        // As the exe check labels-whole finds them: under the inspector's panel, kept for nothing picked by its setting.
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        workspace.places.inspectorAlways(true)
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNode(
            hasTestTag("$NUMBER_FIELD:$OVERLAP_THRESHOLD") and inInspector(),
        )
            .assertExists()
    }

    @Test
    fun theDocumentsOverlapThresholdKeepsItsLabelOnOneLineInANarrowInspector() = uiTest {
        // As it was once seen: the box took all the room it could and the label wrapped onto three lines.
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
        setContent { DittoTheme { Column(Modifier.width(NARROW).testTag(INSPECTOR)) { InspectorContent(session) } } }
        waitForIdle()
        assertEquals(emptyList(), labelsWrapped())
    }

    @Test
    fun everyLabelOfAValueInTheSettingsKeepsOneLine() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoTheme { Column(Modifier.width(SETTINGS)) { PreferencesPages(workspace) } } }
        SettingsPages.entries.forEach { section ->
            onAllNodesWithText(section.title)[0].performClick()
            waitForIdle()
            assertEquals(emptyList(), labelsWrapped(), "in ${section.title}")
        }
    }

    @Test
    fun everyLabelOfAValueInAPartsInspectorKeepsOneLine() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        setContent { DittoTheme { Column(Modifier.width(PANEL)) { InspectorContent(session) } } }
        waitForIdle()
        assertEquals(emptyList(), labelsWrapped())
    }

    @Test
    fun theDocumentsRowNamesStandWholeInEveryLanguage() {
        try {
            Language.entries.forEach { language ->
                Language.speak(language)
                uiTest {
                    val session = Session(SampleModel.document(), SampleModel.TITLE)
                    session.view.enterPart(null)
                    session.view.select(Selection.Empty)
                    setContent { DittoTheme { Column(Modifier.width(PANEL).testTag(INSPECTOR)) { InspectorContent(session) } } }
                    waitForIdle()
                    assertEquals(emptyList(), cutShort(), "cut short in ${language.tag}")
                }
            }
        } finally {
            Language.speak(Language.English)
        }
    }

    /** Each typed value's row whose label takes more than one line. */
    private fun ComposeUiTest.labelsWrapped(): List<String> {
        val boxes = onAllNodes(
            SemanticsMatcher("a value's box") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$NUMBER_FIELD:") == true
            },
        ).fetchSemanticsNodes()
        return boxes.flatMap { box ->
            val label = box.config[SemanticsProperties.TestTag].removePrefix("$NUMBER_FIELD:")
            val labels = onAllNodes(
                SemanticsMatcher("its label") { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.joinToString() == label &&
                        node.config.contains(SemanticsActions.GetTextLayoutResult)
                },
            ).fetchSemanticsNodes()
            labels.filter { node -> layoutsOf(node).any { it.lineCount > 1 } }.map { "$label: wrapped" }
        }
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
        val INSET = 12.dp
        val SETTINGS = 900.dp

        // As narrow as the reference inspector was when the overlap threshold's label wrapped (2026-11-24).
        val NARROW = 240.dp
    }
}
