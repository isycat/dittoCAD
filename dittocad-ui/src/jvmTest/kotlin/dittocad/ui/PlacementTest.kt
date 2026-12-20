package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import com.isycat.editormodule.extension.PanelSide
import com.isycat.editormodule.frame.DOCK_PLACE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Where the view cube and the docked panels stand, and the view menu's showing of the selection, driven as a user would. */
@OptIn(ExperimentalTestApi::class)
class PlacementTest {
    private val preferences = RunPreferences()

    private fun workspace() = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)

    /** Presses [node] at its middle, carries it to [to] in the window, and lets go. */
    private fun ComposeUiTest.carry(node: SemanticsNodeInteraction, to: Offset) {
        val from = node.fetchSemanticsNode().boundsInRoot.center
        node.performMouseInput {
            moveTo(center)
            press()
            moveBy(to - from)
            release()
        }
        waitForIdle()
    }

    @Test
    fun theViewCubeIsCarriedToACornerOrAnEdgesMiddleStandsThereAndIsKeptAndAClickStillTurnsTheView() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        val area = onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot
        assertEquals(Anchor.TOP_RIGHT, workspace.places.cube, "it starts at the top right")
        val camera = session.view.camera
        carry(onNodeWithTag(VIEW_CUBE), Offset(area.left + area.width * 0.1f, area.bottom - area.height * 0.1f))
        assertEquals(Anchor.BOTTOM_LEFT, workspace.places.cube)
        assertEquals(camera, session.view.camera, "letting go after carrying it turns nothing")
        val cube = onNodeWithTag(VIEW_CUBE).fetchSemanticsNode().boundsInRoot
        assertTrue(cube.left < area.left + area.width / 2 && cube.top > area.top + area.height / 2, "it stands at the bottom left: $cube")
        carry(onNodeWithTag(VIEW_CUBE), Offset(area.center.x, area.top + area.height * 0.1f))
        assertEquals(Anchor.TOP_CENTRE, workspace.places.cube)
        val centred = onNodeWithTag(VIEW_CUBE).fetchSemanticsNode().boundsInRoot
        assertEquals(area.center.x, centred.center.x, 1f, "it stands in the top's middle")
        assertEquals(Anchor.TOP_CENTRE, workspace().places.cube, "kept")
        onNodeWithTag(VIEW_CUBE).performMouseInput { click(center) }
        waitForIdle()
        assertNotEquals(camera, session.view.camera, "a click turns the view as ever")
        workspace.resetLayout()
        assertEquals(Anchor.TOP_RIGHT, workspace().places.cube, "and it is put back with the panels")
    }

    @Test
    fun oneActionBarHoldsWhatFitsAtTheBottomsMiddleAndIsCarriedByItsGripAndKept() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        onNodeWithTag(CREATE_BAR).assertExists()
        onNodeWithTag(SELECTION_ACTIONS).assertDoesNotExist()
        session.view.select(Selection.Feature(dittocad.model.document.FeatureId("F1")))
        waitForIdle()
        onNodeWithTag(SELECTION_ACTIONS).assertExists()
        onNode(hasContentDescription("Add box", substring = true) and hasAnyAncestor(hasTestTag(ACTION_BAR))).assertDoesNotExist()
        assertEquals(1, onAllNodesWithTag(ACTION_BAR).fetchSemanticsNodes().size, "one bar")
        assertEquals(Anchor.BOTTOM_CENTRE, workspace.places.bar, "it stands at the bottom's middle at first")
        val area = onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot
        val at = onNodeWithTag(ACTION_BAR).fetchSemanticsNode().boundsInRoot
        assertEquals(area.center.x, at.center.x, 1f, "in the middle")
        assertTrue(at.bottom > area.bottom - area.height / 4, "at the bottom: $at")
        // The bar's middle carried to the top left, wherever its grip is along it.
        val grip = onNodeWithTag(ACTION_BAR_GRIP).fetchSemanticsNode().boundsInRoot.center
        val middle = onNodeWithTag(ACTION_BAR).fetchSemanticsNode().boundsInRoot.center
        carry(onNodeWithTag(ACTION_BAR_GRIP), Offset(area.left + area.width * 0.1f, area.top + area.height * 0.1f) + (grip - middle))
        assertEquals(Anchor.TOP_LEFT, workspace.places.bar)
        assertEquals(Anchor.TOP_LEFT, workspace().places.bar, "kept")
        session.view.select(Selection.Empty)
        assertTrue(workspace.runCommand(SketchCommands.NEW_SKETCH))
        waitForIdle()
        workspace.resetLayout()
        assertEquals(Anchor.BOTTOM_CENTRE, workspace().places.bar, "put back with the panels")
    }

    @Test
    fun theViewCubeAndTheActionBarAtOnePlaceStackInTheOrderTheyAreLetGoInAndItIsKept() = uiTest {
        val workspace = workspace()
        workspace.places.cube = Anchor.BOTTOM_CENTRE
        setContent { DittoScreen(workspace) }
        waitForIdle()
        fun bounds(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds(ACTION_BAR).bottom <= bounds(VIEW_CUBE).top, "at first the cube is at the edge, the bar inside it")
        carry(onNodeWithTag(VIEW_CUBE), Offset(bounds(ACTION_BAR).center.x, bounds(ACTION_BAR).top - ABOVE))
        assertEquals(Anchor.BOTTOM_CENTRE, workspace.places.cube)
        assertTrue(bounds(VIEW_CUBE).bottom <= bounds(ACTION_BAR).top, "let go above the bar, the cube stands on top of it")
        assertFalse(workspace().places.cubeAtEdge, "kept")
        carry(onNodeWithTag(ACTION_BAR_GRIP), Offset(bounds(ACTION_BAR_GRIP).center.x, bounds(VIEW_CUBE).top - ABOVE))
        assertEquals(Anchor.BOTTOM_CENTRE, workspace.places.bar)
        assertTrue(bounds(ACTION_BAR).bottom <= bounds(VIEW_CUBE).top, "the bar let go above the cube stands on top of it")
        workspace.places.cubeAtEdge = false
        workspace.resetLayout()
        assertTrue(workspace().places.cubeAtEdge, "put back with the panels")
    }

    @Test
    fun aDockedPanelGoesWhereThePointerDropsItTheTopIncluded() = uiTest {
        preferences["panel.elements"] = "left,collapsed,272"
        preferences["panel.inspector"] = "left,open,320"
        val workspace = workspace()
        workspace.front!!.let { it.view.select(Selection.Part(it.active)) }
        setContent { DittoScreen(workspace) }
        assertEquals(listOf(Panel.ELEMENTS, Panel.INSPECTOR, Panel.GIT), workspace.panels.order.map(Panel::of))
        val elements = onNodeWithTag("$PANEL_TITLE:${Panel.ELEMENTS.title}").fetchSemanticsNode().boundsInRoot
        val inspector = onNodeWithTag("$PANEL_TITLE:${Panel.INSPECTOR.title}")
        // Just above the folded Elements' title's middle, which the Inspector's own middle stays far below.
        carry(inspector, Offset(inspector.fetchSemanticsNode().boundsInRoot.center.x, elements.center.y - 4f))
        assertEquals(listOf(Panel.INSPECTOR, Panel.ELEMENTS, Panel.GIT), workspace.panels.order.map(Panel::of), "the Inspector goes first")
        assertEquals(PanelSide.LEFT, workspace.panels[Panel.INSPECTOR].side, "still docked at the left")
        assertEquals(null, workspace.panels[Panel.INSPECTOR].at)
    }

    @Test
    fun whereAPanelWouldDockShowsOnlyBelowTheViewCubeAndTheActionBarAtThatEdge() = uiTest {
        val workspace = workspace()
        workspace.places.bar = Anchor.TOP_RIGHT
        setContent { DittoScreen(workspace) }
        val area = onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot
        val bar = onNodeWithTag(ACTION_BAR).fetchSemanticsNode().boundsInRoot
        val cube = onNodeWithTag(VIEW_CUBE).fetchSemanticsNode().boundsInRoot
        assertTrue(bar.top >= cube.bottom, "the bar stands under the cube at the top right: $bar, $cube")
        val elements = onNodeWithTag("$PANEL_TITLE:${Panel.ELEMENTS.title}")
        val from = elements.fetchSemanticsNode().boundsInRoot.center
        elements.performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(area.right - 40f, area.center.y) - from)
        }
        waitForIdle()
        val place = onNodeWithTag(DOCK_PLACE).fetchSemanticsNode().boundsInRoot
        assertTrue(place.top >= bar.bottom, "it starts below the bar, not at the top: $place, $bar")
        assertTrue(place.right > area.center.x, "at the right")
        elements.performMouseInput { release() }
        waitForIdle()
        onNodeWithTag(DOCK_PLACE).assertDoesNotExist()
        assertEquals(PanelSide.RIGHT, workspace.panels[Panel.ELEMENTS].side)
    }

    @Test
    fun theSettingsShowTheSelectionThroughObjectsOrNotAndKeepTheChoice() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        workspace.openSettings()
        setContent { DittoScreen(workspace) }
        assertTrue(session.view.selectionThrough, "the selection shows through at first")
        onNodeWithTag("$VIEW_SETTING:SELECTION_THROUGH").performScrollTo().performClick()
        assertTrue(!session.view.selectionThrough, "Settings turns it off (regression case 499: not the view menu)")
        assertTrue(!checkNotNull(workspace().front).view.selectionThrough, "and that is kept")
        workspace.newDocument()
        assertTrue(!checkNotNull(workspace.front).view.selectionThrough, "a new part takes the choice")
        val fresh = checkNotNull(workspace.front)
        workspace.openSettings()
        waitForIdle()
        onNodeWithTag("$VIEW_SETTING:SELECTION_THROUGH").performScrollTo().performClick()
        assertTrue(fresh.view.selectionThrough, "and on again")
    }
}

// How far above what it is let go over a carried thing's middle is put, in pixels.
private const val ABOVE = 40f
