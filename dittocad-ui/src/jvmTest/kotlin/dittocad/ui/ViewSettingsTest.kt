package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import com.isycat.compose.ditto.GridLook
import dittocad.viewport.BLACK_LEVEL
import dittocad.viewport.Projection
import dittocad.viewport.Smoothing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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
        chosenIn("$VIEW_SETTING:ORBIT", "Cursor")
        chosenIn("$VIEW_SETTING:HANDLES", "Always")
        onNodeWithTag("$VIEW_SETTING:SIGNIFICANT").performScrollTo().performClick()
        onNodeWithTag("$VIEW_SETTING:SELECTION_THROUGH").performScrollTo().performClick()
        onNodeWithTag("$VIEW_SETTING:GRID").performScrollTo().performClick()
        chosenIn(SMOOTHING_TAG, "Off")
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

    @Test
    fun theBlackLevelIsFoundFromItsCommandGivenToThePartsOpenAndKept() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val view = checkNotNull(workspace.front).view
        assertEquals(BLACK_LEVEL, view.blackLevel, "the default at first")
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(ViewCommands.BLACK_LEVEL), "the command, as Ctrl+Space finds it")
        waitForIdle()
        onNodeWithTag("$MATERIAL_VALUE:$BLACK_LEVEL_TITLE").assertIsDisplayed()

        onNodeWithTag("$MATERIAL_VALUE:$BLACK_LEVEL_TITLE").performScrollTo()
        typedIn(hasTestTag("$MATERIAL_VALUE:$BLACK_LEVEL_TITLE")).run {
            performTextReplacement("30")
            performKeyInput { pressKey(Key.Enter) }
        }
        waitForIdle()

        assertEquals(0.3f, view.blackLevel, 1e-6f, "given to the part open")
        val next = checkNotNull(Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences).front).view
        assertEquals(0.3f, next.blackLevel, 1e-6f, "kept between runs")
    }

    @Test
    fun gridOpacityFollowsDynamicGridUpdatesLivePersistsAndRestoresDefault() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val view = checkNotNull(workspace.front).view
        assertEquals(GridLook.OPACITY, view.gridOpacity, "starts at 20%")

        fun viewSection() = settingsUnder(workspace, Language.spoken.view()) { viewSettings(workspace) }
        val names = viewSection().settings.map { it.name }
        val gridAt = names.indexOf(Language.spoken.grid())
        val dynamicAt = names.indexOf(Language.spoken.dynamicGrid())
        val opacityAt = names.indexOf(Language.spoken.gridOpacity())
        val orthoAt = names.indexOf(Language.spoken.gridOnlyInOrtho())
        assertTrue(gridAt >= 0 && dynamicAt == gridAt + 1, "Grid and Dynamic grid stay in Preferences: $names")
        assertEquals(dynamicAt + 1, opacityAt, "Grid opacity sits right after Dynamic grid: $names")
        assertEquals(opacityAt + 1, orthoAt, "Grid only in ortho stays after Grid opacity: $names")
        assertNull(viewSection().settings[opacityAt].default, "no default pill at 20%")

        workspace.openSettings()
        setContent { DittoScreen(workspace) }
        onNodeWithText(Language.spoken.gridOpacity()).performScrollTo().assertIsDisplayed()
        onNodeWithContentDescription(Language.spoken.gridOpacity()).performScrollTo().performMouseInput {
            moveTo(center)
            press()
            repeat(20) { moveBy(Offset(-10f, 0f)) }
            release()
        }
        waitForIdle()
        assertEquals(0f, view.gridOpacity, "dragged to 0% updates the open view live")
        assertEquals(0f, Viewing(preferences).gridOpacity, "0% is kept between runs")

        val changed = viewSection().settings[opacityAt]
        assertEquals("20%", changed.default)
        changed.onDefault()
        waitForIdle()
        assertEquals(GridLook.OPACITY, view.gridOpacity, "default restores 20%")
        assertEquals(GridLook.OPACITY, Viewing(preferences).gridOpacity, "restored 20% is persisted")
    }
}
