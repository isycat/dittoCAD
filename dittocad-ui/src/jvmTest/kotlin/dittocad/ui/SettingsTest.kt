package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The settings: a rail of their sections (153), and the ortho lock where it is looked for, with its angle (160). */
@OptIn(ExperimentalTestApi::class)
class SettingsTest {
    @Test
    fun settingsHaveARailOfSectionsGeneralFirstThenShortcuts() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        workspace.openSettings()
        setContent { DittoScreen(workspace) }
        onNodeWithTag(ORTHO_LOCK).assertExists()
        onNodeWithTag(OFFER_VALUES).assertExists()
        onAllNodesWithTag(KEY_ROW).assertCountEquals(0)
        onNodeWithText("Keyboard").performClick()
        val keys = SemanticsMatcher("a command's keys on the host's keys page") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("keys ${CadKeys.CONTEXT.id}/") == true
        }
        assertTrue(onAllNodes(keys, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "every command's keys")
        onNodeWithTag(ORTHO_LOCK).assertDoesNotExist()
        onNodeWithText("General").performClick()
        onNodeWithTag(ORTHO_LOCK).assertExists()
    }

    @Test
    fun settingsTurnTheOrthoLockOnAndSayHowFarOffFaceOnItLocksAndKeepBoth() = uiTest {
        val preferences = RunPreferences()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val session = checkNotNull(workspace.front)
        workspace.openSettings()
        setContent { DittoScreen(workspace) }
        assertTrue(!session.view.camera.orthoWhenFaceOn, "off at first")
        onNodeWithTag(ORTHO_LOCK).performClick()
        assertTrue(session.view.camera.orthoWhenFaceOn, "the switch turns it on for the parts open")
        assertEquals(5 * PI / 180, session.view.camera.faceOnWithin, 1e-12, "within five degrees at first")
        val within = onNodeWithTag("$NUMBER_FIELD:Within")
        within.performTextReplacement("50")
        within.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(5 * PI / 180, session.view.camera.faceOnWithin, 1e-12, "more than 45 degrees is not taken")
        within.performTextReplacement("2")
        within.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(2 * PI / 180, session.view.camera.faceOnWithin, 1e-12, "a bare number is taken in degrees")
        val next = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences)
        val camera = checkNotNull(next.front).view.camera
        assertTrue(camera.orthoWhenFaceOn, "kept between runs")
        assertEquals(2 * PI / 180, camera.faceOnWithin, 1e-12, "and so is the angle")
        assertEquals(definitionOf("2", dittocad.code.units.Dimension.ANGLE), next.viewing.orthoWithin, "as written")
    }
}
