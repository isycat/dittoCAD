package dittocad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.viewport.Projection
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GridVisibilityTest {
    @Test
    fun theGridFollowsTheProjectionOfTheDrawnFrame() = uiTest {
        val session = Session(Part(), "part")
        val workspace = Workspace(session)
        val view = session.view
        view.camera = view.camera.copy(yaw = PI / 4, pitch = 0.0, turnedToFace = false)
        var drawn: Boolean? = null
        val drawing = ModelDrawing { _, frame, _ -> drawn = frame.backdrop.grid != null }
        setContent {
            CompositionLocalProvider(LocalModelDrawing provides drawing) {
                Viewport(session, menu = {}, opens = { _, _ -> })
            }
        }
        waitForIdle()
        assertEquals(true, drawn)
        workspace.viewing.gridOnlyInOrtho = true
        waitForIdle()
        assertEquals(false, drawn)
        view.camera = view.camera.copy(yaw = 0.0, pitch = 0.0, turnedToFace = true)
        waitForIdle()
        assertEquals(true, drawn)
        view.camera = view.camera.orbited(PI / 4, 0.0)
        waitForIdle()
        assertEquals(false, drawn)
        workspace.viewing.choose(Projection.ORTHOGRAPHIC, workspace.documents)
        waitForIdle()
        assertEquals(true, drawn)
        workspace.viewing.showGrid(false, workspace.documents)
        waitForIdle()
        assertEquals(false, drawn)
    }

    @Test
    fun theEyeMenuAndViewSettingsShareTheSavedChoice() = uiTest {
        val preferences = RunPreferences()
        val first = Session(Part(), "first")
        val workspace = Workspace(first, preferences)
        workspace.viewing.choose(Projection.PERSPECTIVE, workspace.documents)
        setContent { DittoScreen(workspace) }
        onNodeWithTag(VIEW_MENU).performClick()
        onNodeWithText(Language.spoken.gridOnlyInOrtho()).performClick()
        assertFalse(first.view.gridVisible)
        workspace.newDocument()
        assertFalse(checkNotNull(workspace.front).view.gridVisible)
        assertTrue(Viewing(preferences).gridOnlyInOrtho)
        workspace.openSettings()
        onNodeWithTag("$VIEW_SETTING:$ORTHO_GRID_CHOICE").performScrollTo().performClick()
        assertTrue(first.view.gridVisible)
        assertTrue(checkNotNull(workspace.front).view.gridVisible)
        assertFalse(Viewing(preferences).gridOnlyInOrtho)
    }

    @Test
    fun changingTheGridLeavesAllPartsAndTheCameraAlone() {
        fun work(count: Int): Triple<Int, Int, Long> {
            val parts = (1..count).map { Part(id = PartId("P$it")) }
            val session = Session(Document(parts = parts), "parts")
            val workspace = Workspace(session)
            workspace.viewing.choose(Projection.PERSPECTIVE, workspace.documents)
            val evaluations = session.partsEvaluated
            val meshes = session.bodiesMeshed
            val changes = session.view.cameraChanges
            assertTrue(session.view.gridVisible)
            workspace.viewing.gridOnlyInOrtho = true
            assertFalse(session.view.gridVisible)
            return Triple(session.partsEvaluated - evaluations, session.bodiesMeshed - meshes, session.view.cameraChanges - changes)
        }
        assertEquals(Triple(0, 0, 0L), work(10))
        assertEquals(Triple(0, 0, 0L), work(1_000))
    }
}
