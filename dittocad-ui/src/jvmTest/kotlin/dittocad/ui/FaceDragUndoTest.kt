package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.center
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression case 576: a face of a solid read from a file dragged up, then "i also can't ctrl+z any of it", "or rather its
 * just not showing the effects of ctrl+z". A face dragged in the view is one edit: Ctrl+Z takes it back and the view
 * shows the solid as it was, and Ctrl+Y brings it back and shows it so.
 */
@OptIn(ExperimentalTestApi::class)
class FaceDragUndoTest {
    private val cylinder = Solids.cylinder(10.0, 40.0, "cylinder", Frame.WORLD).orThrow()
    private val session = Session(
        StepDocuments.read(StepExport.write("cylinder", listOf(StepSolid("cylinder", cylinder)), "2026-11-18T00:00:00"), "cylinder.step")
            .document,
        "cylinder",
    )

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    /** Whether the solid holds a place of its top: a pull of it, its own face moved, nothing added (report 470). */
    private fun placed() = session.part.features.single().faceLocations.isNotEmpty()

    /** How high the shown solid reaches. */
    private fun shownTop(): Double = session.view.shown.bodies.maxOf { shown -> shown.body.vertices.maxOf { it.position.z } }

    private fun ComposeUiTest.drag(steps: Int = 6, by: Float = 10f) {
        val top = session.scene.faces.first { face ->
            face.face.surface is Plane && face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
        }
        session.view.select(top)
        waitForIdle()
        val handle = assertNotNull(handlesShown(session)).second.single()
        val size = view().fetchSemanticsNode().size
        val screen = assertNotNull(onScreen(handle, session.view.camera, size.width, size.height))
        val grip =
            screen.at +
                screen.along *
                (
                    assertNotNull(
                        seenLengthOf(
                            handle,
                            Seen(session.view.camera, size.width, size.height),
                            with(density) {
                                FACE_ARROW.toPx()
                            },
                        ),
                    ) *
                        0.6f
                    )
        view().performMouseInput {
            moveTo(grip)
            press()
            repeat(steps) { moveBy(screen.along * by, delayMillis = 16) }
            release()
        }
        waitForIdle()
    }

    private fun ComposeUiTest.ctrl(key: Key) {
        onNodeWithTag(APP_ROOT).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }
        waitForIdle()
    }

    /** Report 576. A face dragged up can be dragged back down. */
    @Test
    fun aFaceDraggedUpDragsBackDown() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val before = shownTop()
        drag()
        val pulled = shownTop()
        assertTrue(pulled > before + 1.0, "the drag pulled the top up: $before to $pulled")
        // Pressed again at once where the drag let go, over the arrow it moved there: a drag, not a double click.
        drag(by = -10f)
        val pushed = shownTop()
        assertTrue(pushed < pulled - 1.0, "and a drag down brings it back down: $pulled to $pushed")
    }

    @Test
    fun ctrlZTakesADraggedFaceBackInTheView() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val before = shownTop()
        drag()
        val pulled = shownTop()
        assertTrue(pulled > before + 1.0, "the drag pulled the top up: $before to $pulled")
        assertTrue(placed(), "the top's place held by the solid")
        ctrl(Key.Z)
        assertTrue(!placed(), "the pull is undone")
        assertEquals(before, shownTop(), 1e-6, "and the view shows it undone")
        ctrl(Key.Y)
        assertEquals(pulled, shownTop(), 1e-6, "redone, the view shows it again")
    }

    /** A click on the pulled face's handle, which waits for the model and opens its size to type. */
    private fun ComposeUiTest.clickHandle() {
        mainClock.advanceTimeBy(CLEAR_OF_A_DOUBLE_CLICK)
        onNodeWithTag("$DRAG_HANDLE:${HandleName.DISTANCE}").performMouseInput {
            moveTo(center)
            press()
            release()
        }
        waitForIdle()
        mainClock.advanceTimeBy(CLEAR_OF_A_DOUBLE_CLICK)
    }

    /**
     * Her case, as her screenshot shows it (the handle lit, waiting, "0 mm" over the model): the handle clicked after the
     * pull waits for the model with its size open to type, and the keys go where the keyboard is. Ctrl+Z there undoes the
     * pull and the view shows it, the wait gone with the pull; Ctrl+Y brings both back.
     */
    @Test
    fun ctrlZWhileThePulledHandleWaitsUndoesThePull() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val before = shownTop()
        drag()
        val pulled = shownTop()
        clickHandle()
        assertNotNull(session.view.reaching, "the click left the handle waiting")
        onNode(isFocused()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        waitForIdle()
        assertEquals(before, shownTop(), 1e-6, "undone, wherever the keyboard was")
        assertNull(session.view.reaching, "the wait went with the pull it waited on")
        onNode(isFocused()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Y) } }
        waitForIdle()
        assertEquals(pulled, shownTop(), 1e-6, "redone")
    }

    /** A face dragged up drags back down: a drag on the waiting handle drags it. */
    @Test
    fun theWaitingHandleStillDrags() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        drag()
        val pulled = shownTop()
        clickHandle()
        drag(steps = 3, by = -10f)
        assertTrue(shownTop() < pulled - 1.0, "dragged back down: $pulled to ${shownTop()}")
    }

    /**
     * Ctrl+Z with the face still held takes back that drag, as Escape takes back a tool: what the pointer does until it
     * is let go changes nothing, and no step is left that would bring the undone drag back.
     */
    @Test
    fun ctrlZDuringADragTakesItBackAndLeavesNoStep() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        drag()
        val pulled = shownTop()
        mainClock.advanceTimeBy(CLEAR_OF_A_DOUBLE_CLICK)
        val handle = assertNotNull(handlesShown(session)).second.single()
        val size = view().fetchSemanticsNode().size
        val screen = assertNotNull(onScreen(handle, session.view.camera, size.width, size.height))
        val grip =
            screen.at +
                screen.along *
                (
                    assertNotNull(
                        seenLengthOf(
                            handle,
                            Seen(session.view.camera, size.width, size.height),
                            with(density) {
                                FACE_ARROW.toPx()
                            },
                        ),
                    ) *
                        0.6f
                    )
        view().performMouseInput {
            moveTo(grip)
            press()
            repeat(3) { moveBy(screen.along * -10f, delayMillis = 16) }
        }
        waitForIdle()
        assertTrue(shownTop() < pulled, "held, the drag has moved it")
        ctrl(Key.Z)
        assertEquals(pulled, shownTop(), 1e-6, "the drag under way is taken back")
        view().performMouseInput {
            repeat(2) { moveBy(screen.along * -5f, delayMillis = 16) }
            release()
        }
        waitForIdle()
        assertEquals(pulled, shownTop(), 1e-6, "and the rest of it changes nothing")
        assertEquals(1, session.historyLength, "the pull alone is left to undo")
        ctrl(Key.Z)
        assertTrue(!placed(), "which undoes")
    }

    private companion object {
        // Long enough after a click that the next is not its second.
        const val CLEAR_OF_A_DOUBLE_CLICK = 2_000L
    }
}
