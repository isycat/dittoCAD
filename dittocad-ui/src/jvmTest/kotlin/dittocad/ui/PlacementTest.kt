package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import com.isycat.compose.ditto.BarPlace
import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun oneActionBarHoldsWhatFitsAtTheBottomAndIsCarriedByItsGripAndKept() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        onNodeWithTag(CREATE_BAR).assertExists()
        onNodeWithTag(SELECTION_ACTIONS).assertDoesNotExist()
        session.view.select(Selection.Feature(dittocad.model.document.FeatureId("F1")))
        waitForIdle()
        onNodeWithTag(SELECTION_ACTIONS).assertExists()
        onNodeWithTag(CREATE_BAR).assertDoesNotExist()
        assertEquals(BarPlace.At.Bottom, workspace.places.bar.at, "it stands at the bottom at first")
        val area = onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot
        // Pulled by its grip, the dots at its start, to the view's top edge.
        val first = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(SELECTION_ACTIONS)))[0].fetchSemanticsNode().boundsInRoot
        assertTrue(first.bottom > area.bottom - area.height / 4, "at the bottom: $first")
        val root = onNodeWithTag(APP_ROOT)
        val origin = root.fetchSemanticsNode().boundsInRoot.topLeft
        root.performMouseInput {
            moveTo(Offset(first.left - GRIP_BEFORE, first.center.y) - origin)
            press()
            // To the right as well: before compose-lib 1.0.22 a long bar pulled straight up lands in the corner.
            repeat(4) { moveBy(Offset(area.width / 40, (area.top + 40f - first.center.y) / 4)) }
            release()
        }
        waitForIdle()
        assertEquals(BarPlace.At.Top, workspace.places.bar.at)
        assertEquals(BarPlace.At.Top, workspace().places.bar.at, "kept")
        session.view.select(Selection.Empty)
        assertTrue(workspace.runCommand(SketchCommands.NEW_SKETCH))
        waitForIdle()
        workspace.resetLayout()
        assertEquals(BarPlace.At.Bottom, workspace().places.bar.at, "put back with the panels")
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

// How far before the first tool the middle of the grip is.
private const val GRIP_BEFORE = 14f
