package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.extension.PanelSide
import com.isycat.editormodule.host.OverPlace
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Each column has a stack of panels at its top and one at its bottom, kept where they are put (regression case 325); the
 * inspector stands down with nothing selected unless the settings keep it (324).
 */
@OptIn(ExperimentalTestApi::class)
class PanelStacksTest {
    @Test
    fun aPanelCarriedToAnEdgesLowerHalfDocksInTheStackAtItsBottom() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        setContent { DittoScreen(workspace) }
        val title = onNodeWithTag("$PANEL_TITLE:${Panel.ELEMENTS.title}")
        val view = onNodeWithContentDescription("model view").getBoundsInRoot()
        title.performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(5000f, (view.bottom - view.top).value * 0.7f))
            release()
        }
        waitForIdle()
        assertEquals(OverPlace(PanelSide.RIGHT, collapsed = false, width = 272.dp, bottom = true), workspace.panels[Panel.ELEMENTS])
        val panel = onNodeWithTag("$PANEL:${Panel.ELEMENTS.title}").getBoundsInRoot()
        assertTrue(panel.bottom > view.bottom - 120.dp, "against the bottom: ${panel.bottom} in ${view.bottom}")
        assertEquals(workspace.panels[Panel.ELEMENTS], Workspace(checkNotNull(workspace.front), preferences).panels[Panel.ELEMENTS], "kept")
        // Carried back up the edge, it joins the stack at the top again.
        title.performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(0f, -(view.bottom - view.top).value))
            release()
        }
        waitForIdle()
        assertEquals(false, workspace.panels[Panel.ELEMENTS].bottom)
    }

    @Test
    fun theInspectorShowsForWhatIsSelectedAndWithNothingOnlyWhereTheSettingsKeepIt() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        val inspector = onNodeWithTag("$PANEL:${Panel.INSPECTOR.title}")
        inspector.assertDoesNotExist()
        session.view.select(Selection.Feature(FeatureId("F1")))
        waitForIdle()
        inspector.assertExists()
        session.view.select(Selection.Part(session.active))
        waitForIdle()
        inspector.assertExists()
        session.view.select(Selection.Empty)
        waitForIdle()
        inspector.assertDoesNotExist()
        workspace.places.inspectorAlways(true)
        waitForIdle()
        inspector.assertExists()
        assertTrue(Workspace(session, preferences).places.inspectorAlways, "kept")
        workspace.resetLayout()
        assertTrue(workspace.places.inspectorAlways, "a setting, not part of the layout")
    }
}
