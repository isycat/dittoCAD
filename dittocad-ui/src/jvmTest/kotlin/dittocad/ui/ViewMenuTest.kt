package dittocad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.viewport.Projection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The view menu (CAD-ALIGN-31): Projection and Orbit around open as submenus, every choice and tick takes at once,
 * moves the tick and leaves the menu open so choices can be tried in turn, and Reset view closes it.
 */
@OptIn(ExperimentalTestApi::class)
class ViewMenuTest {
    private fun ComposeUiTest.assertTicked(text: String, expected: Boolean) {
        val node = onNodeWithText(text).fetchSemanticsNode()
        assertEquals(expected, node.config.getOrNull(SemanticsProperties.Selected) == true, "$text ticked")
    }

    @Test
    fun projectionSubmenuChangesProjectionMovesTickShowsFaceOnToggleOnlyWhenChosenAndStaysOpen() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()

        onNodeWithTag(VIEW_MENU).performClick()
        waitForIdle()
        onNodeWithText(PROJECTION_TITLE).assertIsDisplayed()
        onNodeWithText(ORBIT_TITLE).assertIsDisplayed()
        // Projection and Orbit around choices live inside their submenus, not flat in the view menu.
        PROJECTIONS.forEach { (_, title) -> onNodeWithText(title).assertDoesNotExist() }
        ORBITS.forEach { (_, title) -> onNodeWithText(title).assertDoesNotExist() }

        onNodeWithText(PROJECTION_TITLE).performClick()
        waitForIdle()
        val ortho = Language.spoken.orthographic()
        val perspective = Language.spoken.perspective()
        val withOrthoFaces = Language.spoken.perspectiveWithOrthoFaces()
        val faceOn = Language.spoken.orthoWhenOrbitedFaceOn()

        // Default is Perspective with Ortho Faces, so Ortho when orbited face-on shows under it.
        assertTicked(ortho, false)
        assertTicked(perspective, false)
        assertTicked(withOrthoFaces, true)
        onNodeWithText(faceOn).assertIsDisplayed()
        assertTicked(faceOn, false)

        // Toggling Ortho when orbited face-on updates the view, moves its tick, and leaves the menu open.
        for (expected in listOf(true, false)) {
            onNodeWithText(faceOn).performClick()
            waitForIdle()
            assertEquals(expected, workspace.viewing.orthoWhenFaceOn)
            assertEquals(expected, session.view.camera.orthoWhenFaceOn)
            assertTicked(faceOn, expected)
            onNodeWithText(faceOn).assertIsDisplayed()
        }

        // Choosing Orthographic updates the view, moves the tick, hides the face-on option, and stays open.
        onNodeWithText(ortho).performClick()
        waitForIdle()
        assertEquals(Projection.ORTHOGRAPHIC, workspace.viewing.projection)
        assertEquals(Projection.ORTHOGRAPHIC, session.view.camera.projection)
        assertTicked(ortho, true)
        assertTicked(perspective, false)
        assertTicked(withOrthoFaces, false)
        onNodeWithText(faceOn).assertDoesNotExist()
        onNodeWithText(ortho).assertIsDisplayed()

        // Choosing Perspective updates the view, moves the tick, keeps face-on hidden, and stays open.
        onNodeWithText(perspective).performClick()
        waitForIdle()
        assertEquals(Projection.PERSPECTIVE, workspace.viewing.projection)
        assertEquals(Projection.PERSPECTIVE, session.view.camera.projection)
        assertTicked(ortho, false)
        assertTicked(perspective, true)
        assertTicked(withOrthoFaces, false)
        onNodeWithText(faceOn).assertDoesNotExist()
        onNodeWithText(perspective).assertIsDisplayed()

        // Choosing Perspective with Ortho Faces again brings back Ortho when orbited face-on and stays open.
        onNodeWithText(withOrthoFaces).performClick()
        waitForIdle()
        assertEquals(Projection.PERSPECTIVE_WITH_ORTHO_FACES, workspace.viewing.projection)
        assertEquals(Projection.PERSPECTIVE_WITH_ORTHO_FACES, session.view.camera.projection)
        assertTicked(withOrthoFaces, true)
        onNodeWithText(faceOn).assertIsDisplayed()
    }

    @Test
    fun orbitSubmenuChangesOrbitMovesTickAndStaysOpen() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()

        onNodeWithTag(VIEW_MENU).performClick()
        waitForIdle()
        onNodeWithText(ORBIT_TITLE).performClick()
        waitForIdle()

        val choices = ORBITS
        assertTicked(choices.first { it.first == OrbitAbout.SELECTION }.second, true)

        for (target in listOf(OrbitAbout.CURSOR, OrbitAbout.CENTRE, OrbitAbout.SELECTION)) {
            val title = choices.first { it.first == target }.second
            onNodeWithText(title).performClick()
            waitForIdle()
            assertEquals(target, workspace.viewing.orbitAbout)
            assertEquals(target, session.view.orbitAbout)
            choices.forEach { (about, label) -> assertTicked(label, about == target) }
            onNodeWithText(title).assertIsDisplayed()
        }
    }

    @Test
    fun ticksStayOpenAndResetViewClosesTheMenu() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()

        onNodeWithTag(VIEW_MENU).performClick()
        waitForIdle()

        val grid = Language.spoken.grid()
        val gridOrtho = Language.spoken.gridOnlyInOrtho()
        val bloom = BLOOM_TITLE
        val reset = Language.spoken.resetView()

        // Grid toggles off then on, updating its tick while keeping the menu open.
        assertTrue(workspace.viewing.grid)
        assertTicked(grid, true)
        for (expected in listOf(false, true)) {
            onNodeWithText(grid).performClick()
            waitForIdle()
            assertEquals(expected, workspace.viewing.grid)
            assertEquals(expected, session.view.grid)
            assertTicked(grid, expected)
            onNodeWithText(grid).assertIsDisplayed()
        }

        // Grid only in ortho toggles on then off while keeping the menu open.
        assertFalse(workspace.viewing.gridOnlyInOrtho)
        assertTicked(gridOrtho, false)
        for (expected in listOf(true, false)) {
            onNodeWithText(gridOrtho).performClick()
            waitForIdle()
            assertEquals(expected, workspace.viewing.gridOnlyInOrtho)
            assertTicked(gridOrtho, expected)
            onNodeWithText(gridOrtho).assertIsDisplayed()
        }

        // Bloom toggles off then on while keeping the menu open.
        assertTrue(workspace.viewing.bloom)
        assertTicked(bloom, true)
        for (expected in listOf(false, true)) {
            onNodeWithText(bloom).performClick()
            waitForIdle()
            assertEquals(expected, workspace.viewing.bloom)
            assertEquals(expected, session.view.bloom)
            assertTicked(bloom, expected)
            onNodeWithText(bloom).assertIsDisplayed()
        }

        // Reset view reframes the camera and closes the menu.
        val moved = session.view.camera.orbited(0.7, 0.3)
        session.view.camera = moved
        onNodeWithText(reset).performClick()
        waitForIdle()
        assertNotEquals(moved, session.view.camera, "Reset view reframes the camera")
        onNodeWithText(reset).assertDoesNotExist()
        onNodeWithText(PROJECTION_TITLE).assertDoesNotExist()
    }
}
