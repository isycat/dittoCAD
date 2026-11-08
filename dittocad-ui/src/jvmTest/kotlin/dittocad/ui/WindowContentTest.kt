package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.COMMAND_PALETTE_FIELD
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the window shows of the sample model, driven as a user would, off-screen. */
@OptIn(ExperimentalTestApi::class)
class WindowContentTest {
    private fun workspace() = Workspace(Session(SampleModel.document(), SampleModel.TITLE))

    private fun ComposeUiTest.texts(tag: String) =
        onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString(" ") { it.text } }

    @Test
    fun theElementsPanelShowsWhatThePartIsComposedOfAndOpensAnElementInPlace() = runComposeUiTest {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        setContent { App(Workspace(bracket)) }
        assertEquals(listOf("boss"), texts(ELEMENT_ROW))
        assertEquals(listOf("disc extrude", "bore cut", "plate extrude", "slots cut"), texts(VOLUME_ROW))
        onNodeWithContentDescription("Edit in place").performClick()
        assertEquals(ElementId("E1"), bracket.view.editing)
        onNodeWithTag(EDITING_PATH).assertExists()
        assertEquals(listOf("disc extrude", "bore cut"), texts(VOLUME_ROW), "the panel shows what the element is composed of")
        onNode(hasText(PART) and hasAnyAncestor(hasTestTag(EDITING_PATH))).performClick()
        assertEquals(null, bracket.view.editing, "the path goes back to the part")
        onNodeWithTag(EDITING_PATH).assertDoesNotExist()
    }

    @Test
    fun thePartsNameIsShownOnceOnItsTabAndThePanelsAreTitledByWhatTheyShow() = runComposeUiTest {
        setContent { App(workspace()) }
        onAllNodesWithText(SampleModel.TITLE).assertCountEquals(1)
        onNode(hasText("Elements") and hasAnyAncestor(hasTestTag("$PANEL:Elements"))).assertExists()
        onNode(hasText(PART) and hasAnyAncestor(hasTestTag("$PANEL:Inspector"))).assertExists()
    }

    @Test
    fun aPanelTooShortForWhatItHoldsShowsThatThereIsMoreBelowAndScrollsToIt() = runComposeUiTest {
        val workspace = workspace()
        val many = (1..30).fold(workspace.front!!.document) { document, n -> document.withParameter("length$n", "$n mm") }
        workspace.front!!.change(many)
        setContent { App(workspace) }
        onAllNodesWithContentDescription("Scroll up").assertCountEquals(0)
        onNodeWithContentDescription("Scroll down").performClick()
        waitForIdle()
        onNodeWithContentDescription("Scroll up").assertExists()
    }

    @Test
    fun theStatusLineSaysTheEvaluationTime() = runComposeUiTest {
        setContent { App(workspace()) }
        onNodeWithTag(STATUS_LINE).assertExists()
        onNodeWithText("Evaluated in", substring = true).assertExists()
    }

    @Test
    fun selectingAVolumeShowsItsDefinitionAndWhyEachBodyIsATarget() = runComposeUiTest {
        val workspace = workspace()
        setContent { App(workspace) }
        onAllNodesWithTag(VOLUME_ROW)[2].performClick()
        assertEquals(Selection.Feature(FeatureId("F3")), workspace.front?.view?.selection)
        onAllNodesWithText("overlaps").assertCountEquals(2)
        onNodeWithTag("$NUMBER_FIELD:Radius").assertTextContains("hole", substring = true)
        onNodeWithTag("$NUMBER_FIELD:Radius").assertTextContains("= 8 mm", substring = true)
    }

    @Test
    fun theNumberFieldChecksAsItIsTypedAndTakesTheDefinitionOnlyOnEnter() = runComposeUiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        session.view.select(Selection.Feature(FeatureId("F3")))
        val radius = onNodeWithTag("$NUMBER_FIELD:Radius")
        radius.performTextReplacement("hole +")
        onNodeWithText("hole +").assertExists()
        assertEquals("hole", circle(session).radius, "nothing is taken while it does not check")
        radius.performTextReplacement("10")
        radius.assertTextContains("= 10 mm", substring = true)
        radius.performTextReplacement("90 deg")
        onNodeWithText("this is an angle; a length is wanted").assertExists()
        radius.performTextReplacement("hole / 2 + 1 mm")
        radius.assertTextContains("= 5 mm", substring = true)
        radius.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals("hole", circle(session).radius, "Escape puts the definition back")
        radius.performTextReplacement("hole / 2 + 1 mm")
        radius.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("hole / 2 + 1 mm", circle(session).radius, "the definition is kept as typed")
        assertTrue(session.canUndo)
    }

    private fun circle(session: Session) =
        ((session.document.feature(FeatureId("F3")).definition as FeatureDefinition.Extrude).profile as ProfileDefinition.Circle)

    @Test
    fun keysBoundWithoutAModifierLeaveTypingAlone() = runComposeUiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        session.view.select(Selection.Feature(FeatureId("F3")))
        onNodeWithTag("$NUMBER_FIELD:Distance").performClick()
        onNodeWithTag("$NUMBER_FIELD:Distance").performKeyInput { pressKey(Key.H) }
        waitForIdle()
        assertTrue(session.view.hidden.isEmpty(), "H typed into a field hides nothing")
        onNodeWithTag("$NUMBER_FIELD:Distance").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Spacebar) } }
        waitForIdle()
        assertTrue(workspace.paletteOpen, "a key with Ctrl reaches the keymap from a field")
    }

    @Test
    fun aPanelCollapsesToItsEdgeAndMovesSidesAndIsKeptThere() = runComposeUiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        setContent { App(workspace) }
        onAllNodesWithContentDescription("Collapse")[0].performClick()
        assertEquals("left,collapsed,272", preferences["panel.elements"])
        onNodeWithContentDescription(Panel.ELEMENTS.title).performClick()
        onAllNodesWithContentDescription("Move to the right")[0].performClick()
        assertEquals(
            PanelPlace(Side.RIGHT, collapsed = false, width = 272.dp),
            Workspace(checkNotNull(workspace.front), preferences).panels[Panel.ELEMENTS],
        )
    }

    @Test
    fun theTitleBarSearchOpensThePaletteWithItsFieldFocusedAndEscapeClosesIt() = runComposeUiTest {
        val workspace = workspace()
        setContent { App(workspace) }
        onNodeWithText("Commands").performClick()
        assertTrue(workspace.paletteOpen)
        onNodeWithTag(COMMAND_PALETTE_FIELD).assertIsFocused()
        onNodeWithText("Frame all").assertExists()
        onNodeWithText("Ctrl+Z").assertExists()
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertTrue(!workspace.paletteOpen, "Escape closes the palette")
    }

    @Test
    fun aCommandRunFromThePaletteActsOnThePartInFront() = runComposeUiTest {
        val workspace = workspace()
        setContent { App(workspace) }
        workspace.paletteOpen = true
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("new part")
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(2, workspace.parts.size, "New part ran")
        assertTrue(!workspace.paletteOpen)
    }

    @Test
    fun aNewTabOpensOnTheStartPageAndANewPartOpensInIt() = runComposeUiTest {
        val workspace = workspace()
        setContent { App(workspace) }
        onNodeWithContentDescription("New tab (Ctrl+T)").performClick()
        assertTrue(workspace.shown is Tab.Start)
        onAllNodesWithTag(START_CHOICE)[0].performClick()
        assertEquals(2, workspace.tabs.size, "the part opens in the start page's own tab")
        assertEquals(listOf(SampleModel.TITLE, "Untitled part"), workspace.parts.map { it.title })
    }

    @Test
    fun keysAreReboundByPressingThemAndAClashIsShownBeforeItIsMade() = runComposeUiTest {
        val workspace = workspace()
        setContent { App(workspace) }
        workspace.openSettings()
        onNodeWithText("F").performClick()
        onNodeWithTag(KEY_RECORDER).performKeyInput { pressKey(Key.G) }
        waitForIdle()
        assertEquals("G", workspace.keymap.keysFor(Commands.FRAME_ALL))
        onNodeWithText("G").performClick()
        onNodeWithTag(KEY_RECORDER).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.T) } }
        waitForIdle()
        onNodeWithText("Ctrl+T runs New tab.").assertExists()
        assertEquals("G", workspace.keymap.keysFor(Commands.FRAME_ALL), "nothing changes until the clash is settled")
        onNodeWithText("Use for Frame all").performClick()
        assertEquals("Ctrl+T", workspace.keymap.keysFor(Commands.FRAME_ALL))
        assertEquals(null, workspace.keymap.keysFor(Commands.NEW_TAB))
    }

    @Test
    fun closingAPartWithChangesAsksWhatBecomesOfThemFirst() = runComposeUiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        session.setParameter("hole", "6 mm")
        assertTrue(workspace.runCommand(Commands.CLOSE_TAB))
        waitForIdle()
        onNodeWithTag(CONFIRMATION).assertExists()
        onNodeWithText("Save").assertDoesNotExist()
        onNodeWithText("Cancel").performClick()
        assertEquals(Tab.Part(session), workspace.shown, "cancelling keeps the tab")
        assertTrue(workspace.runCommand(Commands.CLOSE_TAB))
        onNodeWithText("Close without saving").performClick()
        assertTrue(workspace.tabs.single() is Tab.Start)
    }

    @Test
    fun thePaletteFindsThePartsFeaturesAndLeavesAnElementToSelectOneOutsideIt() = runComposeUiTest {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(bracket)
        setContent { App(workspace) }
        bracket.view.enter(ElementId("E1"))
        workspace.paletteOpen = true
        onNodeWithTag(COMMAND_PALETTE_FIELD).performTextInput("slots")
        onNodeWithTag(COMMAND_PALETTE_FIELD).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(Selection.Feature(FeatureId("F4")), bracket.view.selection)
        assertEquals(null, bracket.view.editing, "the slots are the part's own, outside the boss")
    }

    @Test
    fun keysReachTheKeymapBeforeAnythingIsFocusedAndAfterAFieldIsLeft() = runComposeUiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { App(workspace) }
        onNodeWithTag(APP_ROOT).assertIsFocused()
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Spacebar) } }
        waitForIdle()
        assertTrue(workspace.paletteOpen, "Ctrl+Space opens the palette with no field focused")
        workspace.paletteOpen = false
        session.view.select(Selection.Feature(FeatureId("F3")))
        waitForIdle()
        onNodeWithTag("$NUMBER_FIELD:Radius").performClick()
        onNodeWithTag("$NUMBER_FIELD:Radius").performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithTag(APP_ROOT).assertIsFocused()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.H) }
        waitForIdle()
        assertTrue(session.view.hidden.isNotEmpty(), "H hides the selection's bodies once the field has let the keyboard go")
    }

    @Test
    fun theMenuListsTheCommandsWithTheirKeys() = runComposeUiTest {
        setContent { App(workspace()) }
        onNodeWithContentDescription("Menu").performClick()
        onNodeWithText("New part").assertExists()
        onNodeWithText("Ctrl+T").assertExists()
        onNodeWithText("Close tab").assertExists()
    }
}
