package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.DarkColors
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.viewport.Picking
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The handles in the view, as the owner reported them in the exe: every handle taken before whatever is in front of or
 * behind it (report 181), lit whole under the pointer (182), the others staying as they were while one is dragged
 * (183), one dead under the pointer always showing (184), and the move handle's squares, each moving the origin in its
 * plane (190).
 */
@OptIn(ExperimentalTestApi::class)
class HandlePickingTest {
    private val sample = Session(SampleModel.document().unlocking("thickness", "hole"), SampleModel.TITLE)
    private val plate = FeatureId("F1")
    private val hole = FeatureId("F3")

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    private fun ComposeUiTest.size() = view().fetchSemanticsNode().size

    /** Where [point] is in the model view, in its pixels. */
    private fun ComposeUiTest.pixel(point: Vec3): Offset {
        val size = size()
        val at = assertNotNull(sample.view.camera.project(point, size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    /** The point a share [along] the way out along the hole's move handle's arrow for [axis]. */
    private fun ComposeUiTest.onArrow(axis: Int, along: Double): Offset {
        val arrow = originHandlesOf(sample.part.feature(hole), sample.evaluation.parameters.inScope)[axis]
        val size = size()
        val reach = assertNotNull(gizmoReach(arrow, sample.view.camera, size.width, size.height, with(density) { GIZMO_LENGTH.toPx() }))
        return pixel(arrow.at + arrow.direction * (reach * along))
    }

    /** A share [along] the way out a face's arrow [handle], on the screen. */
    private fun ComposeUiTest.onFaceArrow(handle: Handle, along: Float): Offset {
        val size = size()
        val screen = assertNotNull(onScreen(handle, sample.view.camera, size.width, size.height))
        return screen.at +
            screen.along *
            (
                assertNotNull(
                    seenLengthOf(
                        handle,
                        Seen(sample.view.camera, size.width, size.height),
                        with(density) {
                            FACE_ARROW.toPx()
                        },
                    ),
                ) *
                    along
                )
    }

    /** The colour at [at] in the model view, as everything over the model draws it. */
    private fun ComposeUiTest.colourAt(at: Offset): Color {
        val corner = view().fetchSemanticsNode().boundsInRoot.topLeft
        return onRoot().captureToImage().toPixelMap()[(corner.x + at.x).roundToInt(), (corner.y + at.y).roundToInt()]
    }

    private fun alike(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) < ALIKE

    private fun originOf(id: FeatureId) = (sample.part.feature(id).definition as ExtrudeFeature).origin

    /**
     * The face handles the view shows: with a volume or feature selected, those on faces the eye sees (BR-27); the plate's
     * width face against the block is not one of them.
     */
    private fun ComposeUiTest.faceHandles(): List<Handle> {
        val all = assertNotNull(handlesShown(sample)).second.filter { it.gizmoAxis == null }
        if (sample.view.selection is Selection.Faces) return all
        val size = size()
        val aim = Aim(sample.view.shown, Picking(sample.view.shown), sample.view.camera, size.width to size.height, 0f)
        return aim.inSight(all, with(density) { FACE_ARROW.toPx() })
    }

    /** The move handle each frame gives the model view to draw, as the GPU draws it in the model ([gizmoOf]). */
    private class Frames {
        var last: dittocad.viewport.ModelFrame? = null
        val drawing = ModelDrawing { _, frame, _ -> last = frame }
        val gizmo get() = last?.gizmo
    }

    /** The colour the move handle's arrow along X is given, or null where it is not drawn. */
    private fun Frames.xArrow(): Color? = gizmo?.parts?.filterIsInstance<dittocad.viewport.GizmoPart.Arrow>()
        ?.firstOrNull { it.axis.normalized().x > ALONG }?.colour?.let { Color(it.red, it.green, it.blue) }

    @Test
    fun theMoveHandleShowsWhateverTheHandleSettingFarFromThePointerToo() = uiTest {
        // The view menu's handle setting is for sizes; the move handle is not one of them (regression case 305).
        val frames = Frames()
        sample.view.select(Selection.Feature(hole))
        Workspace(sample, modelDrawing = frames.drawing).let { made -> setContent { DittoScreen(made) } }
        view().performMouseInput { moveTo(Offset(5f, 5f)) }
        listOf(HandleShow.ALWAYS, HandleShow.NEAR, HandleShow.OFF).forEach { show ->
            sample.view.handleShow = show
            waitForIdle()
            assertNotNull(frames.xArrow(), "$show: the move handle is drawn, far from the pointer")
        }
        sample.view.select(Selection.Empty)
        waitForIdle()
        assertEquals(null, frames.gizmo, "with nothing to move, none")
    }

    @Test
    fun theSizeHandlesStillFollowTheHandleSetting() = uiTest {
        // Only the move handle always shows (report 305): a volume's sizes far from the pointer show only when always.
        sample.view.select(Selection.Feature(plate))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val size = faceHandles().first()
        val tip = onFaceArrow(size, FACE_HEAD)
        view().performMouseInput { moveTo(Offset(5f, 5f)) }
        sample.view.handleShow = HandleShow.ALWAYS
        waitForIdle()
        val drawn = colourAt(tip)
        listOf(HandleShow.NEAR, HandleShow.OFF).forEach { show ->
            sample.view.handleShow = show
            waitForIdle()
            assertTrue(!alike(drawn, colourAt(tip)), "$show: not drawn far from the pointer: ${colourAt(tip)}")
        }
    }

    @Test
    fun aPressAnywhereOnAnArrowTakesItBeforeWhateverIsThereItsHeadIncluded() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val head = onArrow(0, HEAD)
        view().performMouseInput { click(head) }
        waitForIdle()
        assertEquals(HandleName.ORIGIN[0], sample.view.reaching?.handle?.name, "a click on its head takes the arrow")
        assertEquals(Selection.Feature(hole), sample.view.selection, "and picks nothing under it")
    }

    @Test
    fun theHandleUnderThePointerLightsWholeTheMoveHandlesAndAFacesAlike() = uiTest {
        val frames = Frames()
        sample.view.select(Selection.Feature(hole))
        Workspace(sample, modelDrawing = frames.drawing).let { made -> setContent { DittoScreen(made) } }
        // Near the pointer, as the view menu has it by default (report 138).
        view().performMouseInput { moveTo(onArrow(1, 0.1)) }
        waitForIdle()
        assertTrue(alike(assertNotNull(frames.xArrow()), X_AXIS), "drawn in its axis's colour: ${frames.xArrow()}")
        view().performMouseInput { moveTo(onArrow(0, SHAFT.toDouble())) }
        waitForIdle()
        assertTrue(alike(assertNotNull(frames.xArrow()), HANDLE_LIT), "pointed at by its shaft, it lights whole: ${frames.xArrow()}")
        // A picked face's handle, drawn over the model, the same.
        sample.view.select(sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") })
        waitForIdle()
        val distance = faceHandles().single()
        val tip = onFaceArrow(distance, FACE_HEAD)
        assertTrue(alike(colourAt(tip), DarkColors.primary), "drawn in the accent: ${colourAt(tip)}")
        view().performMouseInput { moveTo(onFaceArrow(distance, SHAFT)) }
        waitForIdle()
        assertTrue(alike(colourAt(tip), HANDLE_LIT), "pointed at by its shaft, its head lights too: ${colourAt(tip)}")
    }

    @Test
    fun whileOneHandleIsDraggedTheOthersStayAsTheyWere() = uiTest {
        sample.view.handleShow = HandleShow.NEAR
        sample.view.select(Selection.Feature(plate))
        // From the front left corner, where the plate's start of width and start of height are both seen, far apart.
        sample.view.camera = sample.view.camera.turnedTo(Vec3(-1.0, -1.0, 1.0))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val handles = faceHandles()
        val (held, far) = handles.flatMap { a -> handles.map { b -> a to b } }
            .maxBy { (a, b) -> (onFaceArrow(a, 0f) - onFaceArrow(b, 0f)).getDistance() }
        val grip = onFaceArrow(held, SHAFT)
        val farTip = onFaceArrow(far, FACE_HEAD)
        assertTrue((farTip - grip).getDistance() > with(density) { 150.dp.toPx() }, "the far handle is out of the pointer's reach")
        val along = assertNotNull(onScreen(held, sample.view.camera, size().width, size().height)).along
        view().performMouseInput {
            moveTo(grip)
            press()
            repeat(3) { moveBy(along * 8f, delayMillis = 16) }
        }
        waitForIdle()
        assertNotNull(sample.view.dragging, "held")
        assertFalse(alike(colourAt(farTip), DarkColors.primary), "the far handle does not appear: ${colourAt(farTip)}")
        view().performMouseInput { release() }
    }

    @Test
    fun aHandleDeadUnderThePointerShows() = uiTest {
        sample.view.handleShow = HandleShow.NEAR
        sample.view.select(Selection.Feature(plate))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val handle = faceHandles().first()
        view().performMouseInput { moveTo(onFaceArrow(handle, SHAFT)) }
        waitForIdle()
        assertNotNull(sample.view.pointer, "the view still knows where the pointer is")
        val tip = onFaceArrow(handle, FACE_HEAD)
        assertTrue(alike(colourAt(tip), HANDLE_LIT), "it shows, lit: ${colourAt(tip)}")
    }

    @Test
    fun aSquareOfTheMoveHandleMovesTheOriginInItsPlaneAsOneEdit() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.MOVE_IN[2]}").performMouseInput {
            moveTo(center)
            press()
            repeat(6) { moveBy(Offset(8f, 6f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        val moved = originOf(hole)
        assertNotEquals("70 mm", moved[0], "X moves")
        assertNotEquals("20 mm", moved[1], "Y moves")
        assertEquals("30 mm", moved[2], "Z stays: $moved")
        sample.undo()
        assertEquals(listOf("70 mm", "20 mm", "30 mm"), originOf(hole), "one undo takes the whole drag back")
    }

    @Test
    fun aSquareSeenEdgeOnIsPutAway() = uiTest {
        sample.view.select(Selection.Feature(hole))
        sample.view.camera = sample.view.camera.turnedTo(StandardView.FRONT.direction)
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.MOVE_IN[1]}").assertExists()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.MOVE_IN[0]}").assertDoesNotExist()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.MOVE_IN[2]}").assertDoesNotExist()
    }

    private companion object {
        // Within an arrowhead, past the shaft; partway along a shaft; colours this near in red, green and blue together.
        const val HEAD = 0.9
        const val FACE_HEAD = 0.88f
        const val SHAFT = 0.4f
        const val ALONG = 0.9
        const val ALIKE = 0.15f
    }
}
