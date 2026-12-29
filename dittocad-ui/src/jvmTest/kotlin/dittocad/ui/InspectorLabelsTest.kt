package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import dittocad.model.document.Across
import dittocad.model.document.Axis
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What the inspector says of an element, an instance, a pattern's rows and the MCP setting, in words a user reads without
 * knowing the code (owner, 2026-11-16): each thing says what it is,
 * each action is worded, and each says in a tooltip what it does.
 */
@OptIn(ExperimentalTestApi::class)
class InspectorLabelsTest {
    @Test
    fun anElementSaysWhatItIsAndEachActionIsWordedWithATip() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val session = checkNotNull(workspace.front)
        val boss = session.part.elements.single()
        session.view.select(Selection.Element(boss.id))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onAllNodesWithText("In the part").assertCountEquals(0)
        listOf(EDIT_TITLE, DELETE_TITLE).forEach { onNode(namedAction(it) and inInspector()).assertExists() }
        onNodeWithText(COMBINE_CHILDREN).assertExists()
        onAllNodesWithText("Add all").assertCountEquals(0)
        hover(onNodeWithText(COMBINE_CHILDREN))
        onNodeWithText(COMBINE_CHILDREN_TIP).assertExists()
    }

    /** The pointer brought onto [node] from outside it, held there until its tooltip shows. */
    private fun ComposeUiTest.hover(node: SemanticsNodeInteraction) {
        node.performMouseInput {
            moveTo(Offset(-50f, -50f))
            moveTo(center)
        }
        mainClock.advanceTimeBy(HOVER_MILLIS)
        waitForIdle()
    }

    @Test
    fun anInstanceIsShownAsAnElementLinkedToItsSourceWithItsWholeHierarchy() = uiTest {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        val session = checkNotNull(workspace.front)
        val boss = session.part.elements.single()
        session.view.select(Selection.Element(boss.id))
        workspace.runCommand(INSTANCE)
        val instance = session.part.elements.single { it.link != null }
        session.view.renaming = null
        session.view.select(Selection.Element(instance.id))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        // An icon with a tooltip, never a sentence (regression case 621).
        onNodeWithText(instanceCaption(boss.name)).assertDoesNotExist()
        onNode(hasTestTag(INHERITED_MARK)).assertExists()
        listOf(EDIT_TITLE, MAKE_INDEPENDENT_TITLE).forEach {
            assertTrue(onAllNodes(namedAction(it) and inInspector()).fetchSemanticsNodes().isNotEmpty(), it)
        }
    }

    @Test
    fun aPatternsSecondDirectionIsItsRows() = uiTest {
        val start = Session(BracketModel.document(), BracketModel.TITLE)
        val source = start.part.features.first().id
        val (part, pattern) = start.part.adding("repeat", PatternFeature(source, Placement.Along(Axis.X), across = Across()))
        val workspace = Workspace(Session(part, "rows"))
        checkNotNull(workspace.front).view.select(Selection.Feature(pattern))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithText("Rows").assertExists()
        onNodeWithText("Rows along").assertExists()
        onNodeWithText("Row count").assertExists()
        onNodeWithText("Row spacing").assertExists()
        onAllNodesWithText("Then along").assertCountEquals(0)
    }

    @Test
    fun theMcpSettingSaysWhatItLetsInAndThatItStartsOff() = uiTest {
        val host = object : McpHost {
            override fun start(answer: (String) -> String?): Result<String> = Result.success("http://127.0.0.1:0/mcp")

            override fun stop() = Unit
        }
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE), mcpHost = host)
        // The settings as the host's Preferences show them.
        setContent { DittoTheme { PreferencesPages(workspace) } }
        waitForIdle()
        onNodeWithText(MCP_LABEL).assertExists()
        onNodeWithText(MCP_CAPTION).assertExists()
    }
}

private const val HOVER_MILLIS = 1_000L
