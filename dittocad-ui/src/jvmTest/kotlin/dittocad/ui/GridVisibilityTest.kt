package dittocad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.isycat.compose.ditto.DarkColors
import com.isycat.compose.ditto.GridLook
import com.isycat.compose.ditto.gridLine
import com.isycat.compose.ditto.gridX
import com.isycat.compose.ditto.gridY
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.GridLines
import dittocad.viewport.Projection
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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

    @Test
    fun gridOpacityScalesStrengthsShortCircuitsAtZeroAndRespectsEverySwitch() = uiTest {
        val session = Session(Part(), "part")
        val workspace = Workspace(session)
        val view = session.view
        view.camera = view.camera.copy(yaw = PI / 4, pitch = 0.4, turnedToFace = false)
        var drawn: GridLines? = null
        val drawing = ModelDrawing { _, frame, _ -> drawn = frame.backdrop.grid }
        setContent {
            CompositionLocalProvider(LocalModelDrawing provides drawing) {
                Viewport(session, menu = {}, opens = { _, _ -> })
            }
        }
        waitForIdle()
        val defaultColours = setOf(
            DarkColors.gridLine.copy(alpha = GridLook.strong(GridLook.OPACITY)).toArgb(),
            DarkColors.gridLine.copy(alpha = GridLook.thin(GridLook.OPACITY)).toArgb(),
            DarkColors.gridX.copy(alpha = GridLook.axis(GridLook.OPACITY)).toArgb(),
            DarkColors.gridY.copy(alpha = GridLook.axis(GridLook.OPACITY)).toArgb(),
        )
        assertEquals(defaultColours, checkNotNull(drawn).lines.map { it.argb }.toSet(), "default pastel look")

        workspace.viewing.gridOpacity = 0f
        waitForIdle()
        assertNull(drawn, "0% draws no grid")
        assertFalse(view.gridVisible)

        workspace.viewing.gridOpacity = 1f
        waitForIdle()
        assertTrue(checkNotNull(drawn).lines.all { (it.argb ushr 24) == 0xFF }, "100% draws solid lines")

        workspace.viewing.showGrid(false, workspace.documents)
        waitForIdle()
        assertNull(drawn, "Grid switch off stays off at 100%")

        workspace.viewing.showGrid(true, workspace.documents)
        workspace.viewing.gridOnlyInOrtho = true
        waitForIdle()
        assertNull(drawn, "Grid only in ortho hides perspective grid at 100%")

        workspace.viewing.choose(Projection.ORTHOGRAPHIC, workspace.documents)
        waitForIdle()
        assertNotNull(drawn, "Grid only in ortho shows orthographic grid at 100%")

        workspace.viewing.dynamicGrid = false
        waitForIdle()
        assertNull(checkNotNull(drawn).shown, "Dynamic grid off removes the ground field")

        workspace.viewing.gridOpacity = 0f
        waitForIdle()
        assertNull(drawn, "0% hides non-dynamic orthographic grid too")
    }

    @Test
    fun zeroOpacitySkipsGroundFieldComputation() = uiTest {
        val box = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")
        val parts = listOf(Part(id = PartId("A")).adding("a", box).first, Part(id = PartId("B")).adding("b", box).first)
        val session = Session(Document(parts = parts), "two")
        val workspace = Workspace(session)
        workspace.viewing.gridOpacity = 0f
        var drawn: GridLines? = null
        val drawing = ModelDrawing { _, frame, _ -> drawn = frame.backdrop.grid }
        setContent {
            CompositionLocalProvider(LocalModelDrawing provides drawing) {
                Viewport(session, menu = {}, opens = { _, _ -> })
            }
        }
        waitForIdle()
        assertNull(drawn, "0% draws no grid")
        assertEquals(0, session.view.gridFields, "0% computes no ground field")
        workspace.viewing.gridOpacity = GridLook.OPACITY
        waitUntil { drawn?.shown != null }
        assertTrue(session.view.gridFields > 0, "raising opacity computes the ground field")
    }

    @Test
    fun changingGridOpacityLeavesAllPartsAndTheCameraAlone() {
        fun work(count: Int): Triple<Int, Int, Long> {
            val parts = (1..count).map { Part(id = PartId("P$it")) }
            val session = Session(Document(parts = parts), "parts")
            val workspace = Workspace(session)
            val evaluations = session.partsEvaluated
            val meshes = session.bodiesMeshed
            val changes = session.view.cameraChanges
            workspace.viewing.gridOpacity = 0f
            assertFalse(session.view.gridVisible)
            workspace.viewing.gridOpacity = 1f
            assertTrue(session.view.gridVisible)
            return Triple(session.partsEvaluated - evaluations, session.bodiesMeshed - meshes, session.view.cameraChanges - changes)
        }
        assertEquals(Triple(0, 0, 0L), work(10))
        assertEquals(Triple(0, 0, 0L), work(1_000))
    }
}
