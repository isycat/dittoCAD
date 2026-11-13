package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dittocad.viewport.Projection
import dittocad.viewport.Smoothing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Settings, View: every choice the view menu has is in the settings too, given to the parts open and kept between runs. */
@OptIn(ExperimentalTestApi::class)
class ViewSettingsTest {
    @Test
    fun everyViewChoiceIsInTheSettingsAndIsKept() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val view = checkNotNull(workspace.front).view
        workspace.openSettings()
        setContent { App(workspace) }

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
}
