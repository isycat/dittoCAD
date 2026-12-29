package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 611. A face
 * picked, Chamfer, Enter: chamfered and done, whether its size was typed or not, wherever the keyboard is.
 */
@OptIn(ExperimentalTestApi::class)
class ConfirmToolTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    private fun chamferTheTop() {
        val top = session.evaluation.solids.getValue(BodyId("F1")).faces.single { it.name == FaceName("F1.top") }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        assertTrue(workspace.runCommand(Commands.CHAMFER))
        assertTrue(session.openTool() is OpenTool.Operation, "the chamfer open in its context")
    }

    @Test
    fun enterAloneConfirmsTheChamferAndLeavesIt() = uiTest {
        chamferTheTop()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertNull(session.openTool(), "Enter confirmed it")
        assertTrue(session.part.features.last().definition is BlendFeature, "and the chamfer stays")
    }

    @Test
    fun enterAfterTypingItsSizeTakesItAndConfirms() = uiTest {
        chamferTheTop()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val size = hasTestTag("$NUMBER_FIELD:Distance") and !hasAnyAncestor(hasTestTag(SIZE_EDITOR))
        typedIn(size).performTextReplacement("1.5")
        typedIn(size).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("1.5 mm", (session.part.features.last().definition as BlendFeature).size)
        assertNull(session.openTool(), "taken and confirmed, out of its context")
    }

    /**
     * Report 644. Turning, moving and zooming the view leaves the field typed in with the keyboard.
     */
    @Test
    fun turningMovingAndZoomingTheViewLeaveTheFieldTypedInWithTheKeyboard() = uiTest {
        chamferTheTop()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val size = hasTestTag("$NUMBER_FIELD:Distance") and !hasAnyAncestor(hasTestTag(SIZE_EDITOR))
        typedIn(size).performClick()
        typedIn(size).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.A) } }
        typedIn(size).performTextInput("1")
        waitForIdle()
        val selected = session.view.selection
        val model = onNodeWithContentDescription("model view")
        model.performMouseInput {
            // Turned with the primary button, moved with the middle one, zoomed with the wheel.
            moveTo(center)
            press()
            moveBy(Offset(80f, 30f))
            release()
            press(MouseButton.Tertiary)
            moveBy(Offset(-40f, 20f))
            release(MouseButton.Tertiary)
            scroll(2f)
        }
        waitForIdle()
        onNode(textOf(size) and isFocused()).assertExists("the field typed in keeps the keyboard")
        assertEquals(selected, session.view.selection, "the picks are as they were")
        assertTrue(session.openTool() is OpenTool.Operation, "the chamfer is still open")
        typedIn(size).performTextInput(".5")
        typedIn(size).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("1.5 mm", (session.part.features.last().definition as BlendFeature).size, "what was typed either side is taken")
        assertNull(session.openTool(), "and confirmed")
    }
}
