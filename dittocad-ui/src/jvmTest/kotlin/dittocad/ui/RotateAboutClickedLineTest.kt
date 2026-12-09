package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Report 609. R, an edge clicked, and it is
 * what the volume rotates about, its angle open to type; the number typed turns it that much, one edit.
 */
@OptIn(ExperimentalTestApi::class)
class RotateAboutClickedLineTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val plate = BodyId("F1")

    init {
        sample.view.camera = sample.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
    }

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    private fun ComposeUiTest.pixel(point: Vec3): Offset {
        val size = view().fetchSemanticsNode().size
        val at = assertNotNull(sample.view.camera.project(point, size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    @Test
    fun rThenAnEdgeClickedThenANumberTypedRotatesAboutTheEdge() = uiTest {
        sample.view.select(Selection.Body(plate))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertEquals(true, workspace.runKeys("R"))
        waitForIdle()
        // The plate's top front edge, 70 mm along X at y = 0, z = 20, clicked halfway along.
        val at = pixel(Vec3(35.0, 0.0, 20.0))
        view().performMouseInput { moveTo(at) }
        waitForIdle()
        view().performMouseInput { click(at) }
        waitForIdle()
        val about = assertNotNull(sample.view.tool?.about, "the edge clicked is what it rotates about")
        assertEquals(1.0, kotlin.math.abs(about.direction.x), 1e-9, "along X")
        assertEquals(HandleName.TURN_ABOUT_LINE, sample.view.editingSize, "its angle open to type")
        assertEquals(listOf(plate), sample.movableBodies(), "what moves is still the plate")
        onNodeWithTag(SIZE_EDITOR).assertExists("the angle shown to type")
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))
        field.performTextReplacement("90")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val turned = sample.evaluation.bodies.getValue(plate).bounds
        // The plate, 70 x 40 x 20, a quarter turned about X: 70 x 20 x 40.
        assertEquals(70.0, turned.maxX - turned.minX, 1e-6)
        assertEquals(20.0, turned.maxY - turned.minY, 1e-6)
        assertEquals(40.0, turned.maxZ - turned.minZ, 1e-6)
    }

    @Test
    fun aDigitTypedAfterThePauseThatTakesTheFirstLiveIsKept() = uiTest {
        sample.view.select(Selection.Body(plate))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertEquals(true, workspace.runKeys("R"))
        waitForIdle()
        val at = pixel(Vec3(35.0, 0.0, 20.0))
        view().performMouseInput { moveTo(at) }
        waitForIdle()
        view().performMouseInput { click(at) }
        waitForIdle()
        val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))
        field.performTextInput("9")
        // Typing pauses, as a slow machine makes it: the 9 is taken live, the model turned by it.
        mainClock.advanceTimeBy(PAUSE_MILLIS)
        waitForIdle()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SIZE_EDITOR))).performTextInput("0")
        waitForIdle()
        onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(SIZE_EDITOR))).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val turned = sample.evaluation.bodies.getValue(plate).bounds
        assertEquals(20.0, turned.maxY - turned.minY, 1e-6, "90 typed, a quarter turn")
        assertEquals(40.0, turned.maxZ - turned.minZ, 1e-6)
        sample.undo()
        waitForIdle()
        val back = sample.evaluation.bodies.getValue(plate).bounds
        assertEquals(40.0, back.maxY - back.minY, 1e-6, "one undo takes the whole turn back, the 9 taken live with it")
    }

    private companion object {
        const val PAUSE_MILLIS = 1_000L
    }
}
