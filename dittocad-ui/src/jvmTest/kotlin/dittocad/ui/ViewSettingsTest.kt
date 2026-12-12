package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.viewport.BLACK_LEVEL
import dittocad.viewport.Projection
import dittocad.viewport.Smoothing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Settings, View: every choice the view menu has is in the settings too, given to the parts open and kept between runs. */
@OptIn(ExperimentalTestApi::class)
class ViewSettingsTest {
    @Test
    fun everyViewChoiceIsInTheSettingsAndIsKept() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val view = checkNotNull(workspace.front).view
        workspace.openSettings()
        setContent { DittoScreen(workspace) }

        onNodeWithTag(PROJECTION_SETTING).performScrollTo().performClick()
        onNodeWithText("Orthographic").performClick()
        onNodeWithTag("$VIEW_SETTING:${OrbitAbout.CURSOR.name}").performScrollTo().performClick()
        onNodeWithTag("$VIEW_SETTING:HANDLES:${HandleShow.ALWAYS.name}").performScrollTo().performClick()
        onNodeWithTag("$VIEW_SETTING:SIGNIFICANT").performScrollTo().performClick()
        onNodeWithTag("$VIEW_SETTING:SELECTION_THROUGH").performScrollTo().performClick()
        onNodeWithTag("$VIEW_SETTING:GRID").performScrollTo().performClick()
        onNodeWithTag("$SMOOTHING_TAG:${Smoothing.OFF.name}").performScrollTo().performClick()
        waitForIdle()

        assertEquals(Projection.ORTHOGRAPHIC, view.camera.projection, "the projection, given to the part open")
        assertEquals(OrbitAbout.CURSOR, view.orbitAbout)
        assertEquals(HandleShow.ALWAYS, view.handleShow)
        assertEquals(FaceSizes.EVERY_EDGE, view.faceSizes, "every edge's size, the significant ones' switch off")
        assertFalse(view.selectionThrough)
        assertFalse(view.grid)
        assertEquals(Smoothing.OFF, view.smoothing)

        val next = checkNotNull(Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences).front).view
        assertEquals(Projection.ORTHOGRAPHIC, next.camera.projection, "kept between runs")
        assertEquals(OrbitAbout.CURSOR, next.orbitAbout)
        assertEquals(HandleShow.ALWAYS, next.handleShow)
        assertEquals(FaceSizes.EVERY_EDGE, next.faceSizes)
        assertFalse(next.selectionThrough)
        assertFalse(next.grid)
        assertEquals(Smoothing.OFF, next.smoothing)
    }

    /**
     * A setting scrolled to the foot of the page is clicked where it shows: the page's arrow stands in the gutter at the
     * start, never over a control, as it stood over Smoothing's Off once Preferences grew wider.
     */
    @Test
    fun thePagesArrowCoversNoSetting() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), RunPreferences())
        workspace.openSettings()
        setContent { DittoScreen(workspace) }
        onNodeWithTag("$SMOOTHING_TAG:${Smoothing.OFF.name}").performScrollTo()
        waitForIdle()
        val arrow = onNodeWithContentDescription(Language.spoken.scrollDown()).fetchSemanticsNode()
        val page = onNodeWithTag(SETTINGS_PAGE).fetchSemanticsNode().boundsInRoot
        val covered = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
            .filter { it.id != arrow.id && it.boundsInRoot.overlaps(arrow.boundsInRoot) }
            .map { it.boundsInRoot }
        assertTrue(arrow.boundsInRoot.left - page.left < GUTTER, "the arrow stands at the page's start: ${arrow.boundsInRoot} on $page")
        assertEquals(emptyList(), covered, "controls under the arrow")
    }

    @Test
    fun theBlackLevelIsFoundFromItsCommandGivenToThePartsOpenAndKept() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val view = checkNotNull(workspace.front).view
        assertEquals(BLACK_LEVEL, view.blackLevel, "the default at first")
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(ViewCommands.BLACK_LEVEL), "the command, as Ctrl+Space finds it")
        waitForIdle()

        val box = onNodeWithTag("$MATERIAL_VALUE:$BLACK_LEVEL_TITLE").performScrollTo()
        box.performClick()
        box.performTextReplacement("30")
        box.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()

        assertEquals(0.3f, view.blackLevel, 1e-6f, "given to the part open")
        val next = checkNotNull(Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences).front).view
        assertEquals(0.3f, next.blackLevel, 1e-6f, "kept between runs")
    }
}

/** How far in from the page's start, in pixels at the tests' density, its arrow stands at most: within the page's gutter. */
private const val GUTTER = 32f
