package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.BarPlace
import com.isycat.compose.ditto.Edge
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The panels over the view are compose-lib's: carried by their headings they dock at either edge, share a place as tabs or
 * float, their edges size them, a press folds them, and where they stand is kept from run to run and is the same in every
 * tab. The inspector stands down with nothing selected unless the settings keep it (regression case 324).
 */
@OptIn(ExperimentalTestApi::class)
class PanelStacksTest {
    private val preferences = RunPreferences()
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private var workspace = Workspace(session, preferences)

    private fun ComposeUiTest.view(): Rect = onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.opened(): Rect {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        return view()
    }

    /** Whether [panel] is in the column at [side]. */
    private fun docked(panel: Panel, side: Edge) = workspace.panels.docked(side, listOf(panel.key))

    private fun floats(panel: Panel) = Edge.entries.none { docked(panel, it) }

    /** How the panels stand in the next run. */
    private fun ComposeUiTest.nextRun(): Workspace {
        mainClock.advanceTimeBy(RESTED)
        waitForIdle()
        return Workspace(session, preferences)
    }

    @Test
    fun aPressOnAHeadingFoldsItAndAnotherOpensItAndASmallShakeIsAPress() = uiTest {
        opened()
        val tall = workspace.at(Panel.ELEMENTS)
        pressHeading(workspace, Panel.ELEMENTS)
        assertTrue(workspace.panels.folded(Panel.ELEMENTS))
        assertEquals(36f, workspace.at(Panel.ELEMENTS).height, 1f, "only its heading")
        assertTrue(nextRun().panels.folded(Panel.ELEMENTS), "kept")
        val at = workspace.headingOf(Panel.ELEMENTS)
        onAllNodes(isRoot())[0].performMouseInput {
            moveTo(at)
            press()
            moveBy(Offset(3f, 2f))
            release()
        }
        waitForIdle()
        assertFalse(workspace.panels.folded(Panel.ELEMENTS))
        assertEquals(tall, workspace.at(Panel.ELEMENTS), "where it was, as large")
    }

    @Test
    fun aPanelFloatsWhereItIsLetGoAndDocksAtTheEdgeItIsLetGoNear() = uiTest {
        val view = opened()
        val was = workspace.at(Panel.ELEMENTS)
        val grip = workspace.headingOf(Panel.ELEMENTS) - was.topLeft
        carry(workspace, Panel.ELEMENTS, view.center)
        assertTrue(floats(Panel.ELEMENTS))
        assertEquals(view.center, workspace.at(Panel.ELEMENTS).topLeft + grip, "under the pointer")
        assertEquals(was.width, workspace.at(Panel.ELEMENTS).width)
        carry(workspace, Panel.ELEMENTS, Offset(view.right - 10f, view.center.y))
        assertTrue(docked(Panel.ELEMENTS, Edge.Right))
        assertEquals(view.right - 10f, workspace.at(Panel.ELEMENTS).right, 1f)
        assertEquals(view.top + 10f, workspace.at(Panel.ELEMENTS).top, 1f)
        val next = nextRun().panels
        assertTrue(next.docked(Edge.Right, listOf(Panel.ELEMENTS.key)), "kept")
        val cube = onNodeWithTag(VIEW_CUBE).fetchSemanticsNode().boundsInRoot
        assertTrue(cube.right < workspace.at(Panel.ELEMENTS).left, "the cube stands beside it: $cube")
        workspace.resetLayout()
        waitForIdle()
        assertEquals(was, workspace.at(Panel.ELEMENTS), "put back")
    }

    @Test
    fun escapePutsACarriedPanelBack() = uiTest {
        val view = opened()
        val was = workspace.at(Panel.ELEMENTS)
        carry(workspace, Panel.ELEMENTS, view.center, drops = false)
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        onAllNodes(isRoot())[0].performMouseInput { release() }
        waitForIdle()
        assertEquals(was, workspace.at(Panel.ELEMENTS))
        assertTrue(docked(Panel.ELEMENTS, Edge.Left))
    }

    @Test
    fun aPanelGoesAmongTheOthersWhereItIsLetGoAndOntoAHeadingAsATab() = uiTest {
        session.view.select(Selection.Part(session.active))
        val view = opened()
        val parameters = workspace.at(Panel.PARAMETERS)
        assertTrue(parameters.top > workspace.at(Panel.INSPECTOR).bottom, "each group is a panel of its own")
        carry(workspace, Panel.PARAMETERS, Offset(view.right - 100f, workspace.at(Panel.INSPECTOR).top - 6f))
        assertTrue(workspace.at(Panel.PARAMETERS).bottom < workspace.at(Panel.INSPECTOR).top, "above it now")
        // Back under it, and from there onto its heading.
        carry(workspace, Panel.PARAMETERS, Offset(view.right - 100f, workspace.at(Panel.INSPECTOR).bottom + 6f))
        assertTrue(workspace.at(Panel.PARAMETERS).top > workspace.at(Panel.INSPECTOR).bottom, "under it again")
        carry(workspace, Panel.PARAMETERS, workspace.headingOf(Panel.INSPECTOR))
        assertEquals(workspace.at(Panel.INSPECTOR), workspace.at(Panel.PARAMETERS), "they share one place")
        onNodeWithTag(MAIN_PANEL).assertDoesNotExist()
        // The other is asked for, and comes to the front.
        workspace.panels.show(Panel.INSPECTOR)
        waitForIdle()
        onNodeWithTag(MAIN_PANEL).assertIsDisplayed()
    }

    @Test
    fun theFreeEdgeMakesTheColumnWiderAndADoublePressUndoesThat() = uiTest {
        opened()
        val was = workspace.at(Panel.ELEMENTS)
        val edge = Offset(was.right + 2f, was.center.y)
        val root = onAllNodes(isRoot())[0]
        root.performMouseInput {
            moveTo(edge)
            press()
            moveBy(Offset(30f, 0f))
            moveBy(Offset(30f, 0f))
            release()
        }
        waitForIdle()
        assertEquals(was.width + 60f, workspace.at(Panel.ELEMENTS).width, 2f)
        assertEquals(workspace.panels.width(Edge.Left), nextRun().panels.width(Edge.Left), "kept")
        mainClock.advanceTimeBy(APART)
        val wide = Offset(workspace.at(Panel.ELEMENTS).right + 2f, was.center.y)
        root.performMouseInput {
            click(wide)
            advanceEventTime(DOUBLE)
            click(wide)
        }
        waitForIdle()
        assertEquals(was.width, workspace.at(Panel.ELEMENTS).width, 1f)
    }

    @Test
    fun theBottomEdgeMakesAPanelTallerAndLowerAndADoublePressUndoesThat() = uiTest {
        opened()
        val was = workspace.at(Panel.ELEMENTS)
        val root = onAllNodes(isRoot())[0]
        fun pulled(by: Float) {
            val at = workspace.at(Panel.ELEMENTS).bottomCenter
            root.performMouseInput {
                moveTo(at)
                press()
                moveBy(Offset(0f, by / 2))
                moveBy(Offset(0f, by / 2))
                release()
            }
            waitForIdle()
        }
        pulled(-60f)
        assertEquals(was.height - 60f, workspace.at(Panel.ELEMENTS).height, 2f)
        pulled(40f)
        assertEquals(was.height - 20f, workspace.at(Panel.ELEMENTS).height, 2f)
        mainClock.advanceTimeBy(APART)
        val foot = workspace.at(Panel.ELEMENTS).bottomCenter
        root.performMouseInput {
            click(foot)
            advanceEventTime(DOUBLE)
            click(foot)
        }
        waitForIdle()
        assertEquals(was, workspace.at(Panel.ELEMENTS), "its own height again")
    }

    @Test
    fun theColumnGoesNoNarrowerThan220AndNoWiderThan560() = uiTest {
        opened()
        listOf(-600f to 220f, 900f to 560f).forEach { (by, ends) ->
            val at = workspace.at(Panel.ELEMENTS).let { Offset(it.right + 2f, it.center.y) }
            onAllNodes(isRoot())[0].performMouseInput {
                moveTo(at)
                press()
                moveBy(Offset(by / 2, 0f))
                moveBy(Offset(by / 2, 0f))
                release()
            }
            waitForIdle()
            assertEquals(ends, workspace.at(Panel.ELEMENTS).width, 1f)
        }
    }

    @Test
    fun aHeadingsMenuFoldsDocksAndFloatsAlsoWhereItShowsOneNamedThing() = uiTest {
        session.view.select(Selection.Feature(FeatureId("F1")))
        opened()
        fun choose(panel: Panel, entry: String) {
            val at = workspace.headingOf(panel)
            onAllNodes(isRoot())[0].performMouseInput { click(at, MouseButton.Secondary) }
            waitForIdle()
            onNodeWithText(entry).performMouseInput { click() }
            waitForIdle()
        }
        listOf(Panel.ELEMENTS to Edge.Left, Panel.INSPECTOR to Edge.Right).forEach { (panel, side) ->
            choose(panel, "Fold")
            assertTrue(workspace.panels.folded(panel), "$panel folds")
            choose(panel, "Open")
            assertFalse(workspace.panels.folded(panel), "$panel opens")
            choose(panel, "Float")
            assertTrue(floats(panel), "$panel floats")
            choose(panel, "Dock left")
            assertTrue(docked(panel, Edge.Left), "$panel docks left")
            choose(panel, "Dock right")
            assertTrue(docked(panel, Edge.Right), "$panel docks right")
            if (side == Edge.Left) choose(panel, "Dock left")
        }
    }

    @Test
    fun tabHidesThePanelsWhileTheViewHasTheKeyboardAndShowsThemAgain() = uiTest {
        session.view.select(Selection.Feature(FeatureId("F1")))
        opened()
        val was = workspace.at(Panel.ELEMENTS)
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        listOf(Panel.ELEMENTS, Panel.INSPECTOR).forEach { assertNull(workspace.panels.bounds(it), "$it") }
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertEquals(was, workspace.at(Panel.ELEMENTS), "where it was")
        // In a field Tab goes on to the next, and nothing hides.
        onAllNodes(hasSetTextAction() and inInspector())[0].performMouseInput { click() }
        waitForIdle()
        onNode(isFocused()).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertFalse(workspace.panels.hidden)
    }

    @Test
    fun aTabThatComesToTheFrontHasThePanelsWhereTheLastOneLeftThem() = uiTest {
        val view = opened()
        val first = workspace.shown
        workspace.open(Tab.Part(Session(SampleModel.document(), "second")))
        waitForIdle()
        carry(workspace, Panel.ELEMENTS, view.center)
        val floating = workspace.at(Panel.ELEMENTS)
        workspace.show(first)
        waitForIdle()
        assertEquals(floating, workspace.at(Panel.ELEMENTS), "drawn there, and known to be")
        assertTrue(floats(Panel.ELEMENTS))
    }

    @Test
    fun theInspectorsHeadingRenamesWhatIsPicked() = uiTest {
        session.view.select(Selection.Feature(FeatureId("F1")))
        opened()
        val at = workspace.headingOf(Panel.INSPECTOR)
        onAllNodes(isRoot())[0].performMouseInput { click(at, MouseButton.Secondary) }
        waitForIdle()
        onNodeWithText(Language.spoken.rename()).performMouseInput { click() }
        waitForIdle()
        val name = session.part.feature(FeatureId("F1")).name
        val field = onAllNodes(hasSetTextAction() and hasText(name))[0]
        field.performTextReplacement("Base")
        onAllNodes(hasSetTextAction() and hasText("Base"))[0].performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("Base", session.part.feature(FeatureId("F1")).name)
        onNode(inspectorTitled("Base")).assertExists()
    }

    @Test
    fun anOpenToolsPanelShowsOverTheOthersEvenWhereTheyAreHidden() = uiTest {
        session.view.select(Selection.Feature(FeatureId("F1")))
        opened()
        workspace.panels.hidden = true
        waitForIdle()
        assertNull(workspace.panels.bounds(Panel.ELEMENTS))
        workspace.foldPanels()
        session.openMove(ToolHandle.MOVE)
        waitForIdle()
        onNodeWithTag(TOOL_PANEL).assertIsDisplayed()
        assertNotNull(workspace.panels.bounds(Panel.ELEMENTS))
    }

    @Test
    fun theInspectorShowsForWhatIsSelectedAndWithNothingOnlyWhereTheSettingsKeepIt() = uiTest {
        opened()
        val shows = { workspace.panels.bounds(Panel.INSPECTOR) != null }
        assertFalse(shows())
        session.view.select(Selection.Feature(FeatureId("F1")))
        waitForIdle()
        assertTrue(shows())
        session.view.select(Selection.Part(session.active))
        waitForIdle()
        assertTrue(shows())
        session.view.select(Selection.Empty)
        waitForIdle()
        assertFalse(shows())
        workspace.places.inspectorAlways(true)
        waitForIdle()
        assertTrue(shows())
        assertTrue(Workspace(session, preferences).places.inspectorAlways, "kept")
        workspace.resetLayout()
        assertTrue(workspace.places.inspectorAlways, "a setting, not part of the layout")
    }

    @Test
    fun aLayoutKeptBeforeTheSharedPanelsSurvives() {
        val store = toolkit.files.Preferences(java.nio.file.Files.createTempDirectory("panels").resolve("preferences"))
        assertNull(overPanelsPlaces(store), "never moved")
        store.write("panel.elements", "right,collapsed,300")
        store.write("panel.inspector", "left,open,360")
        store.write("panel.git", "left:bottom,open,240,200,150")
        store.write("panel.order", "inspector,elements,git")
        val panels = Workspace(session, preferences, panelsBefore = overPanelsPlaces(store)).panels
        listOf(Panel.INSPECTOR, Panel.LINKS).forEach { assertTrue(panels.docked(Edge.Left, listOf(it.key)), "$it") }
        assertTrue(panels.docked(Edge.Right, listOf(Panel.ELEMENTS.key)) && panels.folded(Panel.ELEMENTS))
        assertEquals(listOf(360.dp, 300.dp), listOf(panels.width(Edge.Left), panels.width(Edge.Right)))
        assertTrue(Edge.entries.none { panels.docked(it, listOf(Panel.GIT.key)) }, "it floats")
        store.write("panel.git", "left:bottom,open,240")
        val docked = Workspace(session, preferences, panelsBefore = overPanelsPlaces(store)).panels
        assertTrue(docked.docked(Edge.Left, listOf(Panel.GIT.key)))
        assertTrue("low|git" in docked.saved.lines(), "docked at the foot, it stands there still: ${docked.saved}")
    }

    @Test
    fun aLayoutLeftOnTheOldPanelsStandsAsItWas() = uiTest {
        val store = toolkit.files.Preferences(java.nio.file.Files.createTempDirectory("panels").resolve("preferences"))
        store.write("panel.elements", "left,open,316")
        store.write("panel.inspector", "right,open,318")
        preferences["panel.action-bar"] = "bottom_centre"
        session.view.select(Selection.Feature(FeatureId("F1")))
        workspace = Workspace(session, preferences, panelsBefore = overPanelsPlaces(store))
        val view = opened()
        val elements = workspace.at(Panel.ELEMENTS)
        assertEquals(view.left + 10f to 316f, elements.left to elements.width)
        assertEquals(view.right - 10f to 318f, workspace.at(Panel.INSPECTOR).let { it.right to it.width })
        assertFalse(workspace.panels.folded(Panel.ELEMENTS) || workspace.panels.folded(Panel.INSPECTOR))
        assertEquals(BarPlace.At.Bottom, workspace.places.bar.at)
        // Moved since, the new place is the one kept, and the old one never comes back.
        carry(workspace, Panel.ELEMENTS, view.center)
        mainClock.advanceTimeBy(RESTED)
        waitForIdle()
        val next = Workspace(session, preferences, panelsBefore = overPanelsPlaces(store)).panels
        assertTrue(Edge.entries.none { next.docked(it, listOf(Panel.ELEMENTS.key)) }, "it floats")
        assertEquals(318.dp, next.width(Edge.Right))
    }

    @Test
    fun tabWhileAPanelIsCarriedLosesNoPanel() = uiTest {
        val view = opened()
        carry(workspace, Panel.ELEMENTS, view.center, drops = false)
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        onAllNodes(isRoot())[0].performMouseInput { release() }
        waitForIdle()
        if (workspace.panels.hidden) onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        assertFalse(workspace.panels.hidden)
        assertTrue(view.contains(workspace.at(Panel.ELEMENTS).topLeft), "in the view: ${workspace.at(Panel.ELEMENTS)}")
        carry(workspace, Panel.ELEMENTS, Offset(view.left + 10f, view.center.y))
        assertTrue(docked(Panel.ELEMENTS, Edge.Left), "and carried as before")
    }

    @Test
    fun escapeWithTwoDocumentsOpenPutsThePanelBackInBoth() = uiTest {
        val view = opened()
        val first = workspace.shown
        workspace.open(Tab.Part(Session(SampleModel.document(), "second")))
        waitForIdle()
        val was = workspace.at(Panel.ELEMENTS)
        carry(workspace, Panel.ELEMENTS, view.center, drops = false)
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.Escape) }
        onAllNodes(isRoot())[0].performMouseInput { release() }
        waitForIdle()
        assertEquals(was, workspace.at(Panel.ELEMENTS))
        workspace.show(first)
        waitForIdle()
        assertEquals(was, workspace.at(Panel.ELEMENTS))
        assertTrue(docked(Panel.ELEMENTS, Edge.Left))
    }

    @Test
    fun inASmallWindowEveryPanelStaysInTheViewAlsoOneThatFloatedInALargeOne() = uiTest {
        session.view.select(Selection.Feature(FeatureId("F1")))
        var size by mutableStateOf(DpSize(1000.dp, 700.dp))
        setContent { Box(Modifier.size(size)) { DittoScreen(workspace) } }
        waitForIdle()
        carry(workspace, Panel.ELEMENTS, view().let { Offset(it.right - 420f, it.bottom - 200f) })
        size = SMALL
        waitForIdle()
        val small = view()
        listOf(Panel.ELEMENTS, Panel.INSPECTOR).forEach { panel ->
            val at = workspace.at(panel)
            assertTrue(
                at.left >= small.left && at.right <= small.right && at.top >= small.top && at.bottom <= small.bottom,
                "$panel at $at in $small",
            )
        }
        carry(workspace, Panel.ELEMENTS, Offset(small.left + 10f, small.center.y))
        assertTrue(docked(Panel.ELEMENTS, Edge.Left), "it docks there as in a large one")
    }

    private companion object {
        val SMALL = DpSize(640.dp, 420.dp)

        // Past the pause after which the places are kept.
        const val RESTED = 400L

        // Two presses that are two, and two that are one double press.
        const val APART = 600L
        const val DOUBLE = 100L
    }
}
