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
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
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

    private fun faceHandles() = assertNotNull(handlesShown(sample)).second.filter { it.gizmoAxis == null }

    @Test
    fun theMoveHandleShowsWhateverTheHandleSettingFarFromThePointerToo() = uiTest {
        // The view menu's handle setting is for sizes; the move handle is not one of them (owner report 305).
        sample.view.select(Selection.Feature(hole))
        setContent { App(Workspace(sample)) }
        val onX = onArrow(0, 0.6)
        view().performMouseInput { moveTo(Offset(5f, 5f)) }
        sample.view.handleShow = HandleShow.ALWAYS
        waitForIdle()
        val drawn = colourAt(onX)
        sample.view.select(Selection.Empty)
        waitForIdle()
        val bare = colourAt(onX)
        assertTrue(!alike(bare, drawn), "the arrow is drawn ($drawn) over what is there without it ($bare)")
        sample.view.select(Selection.Feature(hole))
        listOf(HandleShow.NEAR, HandleShow.OFF).forEach { show ->
            sample.view.handleShow = show
            waitForIdle()
            assertTrue(alike(drawn, colourAt(onX)), "$show: drawn, far from the pointer: ${colourAt(onX)}")
        }
    }

    @Test
    fun theSizeHandlesStillFollowTheHandleSetting() = uiTest {
        // Only the move handle always shows (report 305): a volume's sizes far from the pointer show only when always.
        sample.view.select(Selection.Feature(plate))
        setContent { App(Workspace(sample)) }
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
        setContent { App(Workspace(sample)) }
        val head = onArrow(0, HEAD)
        view().performMouseInput { click(head) }
        waitForIdle()
        assertEquals(HandleName.ORIGIN[0], sample.view.reaching?.handle?.name, "a click on its head takes the arrow")
        assertEquals(Selection.Feature(hole), sample.view.selection, "and picks nothing under it")
    }

    @Test
    fun theHandleUnderThePointerLightsWholeTheMoveHandlesAndAFacesAlike() = uiTest {
        sample.view.select(Selection.Feature(hole))
        setContent { App(Workspace(sample)) }
        val head = onArrow(0, HEAD)
        // Near the pointer, as the view menu has it by default (report 138).
        view().performMouseInput { moveTo(onArrow(1, 0.1)) }
        waitForIdle()
        assertTrue(alike(colourAt(head), X_AXIS), "drawn in its axis's colour: ${colourAt(head)}")
        view().performMouseInput { moveTo(onArrow(0, SHAFT.toDouble())) }
        waitForIdle()
        assertTrue(alike(colourAt(head), HANDLE_LIT), "pointed at by its shaft, its head lights too: ${colourAt(head)}")
        // A picked face's handle, the same.
        sample.view.select(sample.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.top") })
        waitForIdle()
        val distance = faceHandles().single()
        val tip = onFaceArrow(distance, FACE_HEAD)
        assertTrue(alike(colourAt(tip), DittoColorScheme.primary), "drawn in the accent: ${colourAt(tip)}")
        view().performMouseInput { moveTo(onFaceArrow(distance, SHAFT)) }
        waitForIdle()
        assertTrue(alike(colourAt(tip), HANDLE_LIT), "pointed at by its shaft, its head lights too: ${colourAt(tip)}")
    }

    @Test
    fun whileOneHandleIsDraggedTheOthersStayAsTheyWere() = uiTest {
        sample.view.handleShow = HandleShow.NEAR
        sample.view.select(Selection.Feature(plate))
        setContent { App(Workspace(sample)) }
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
        assertFalse(alike(colourAt(farTip), DittoColorScheme.primary), "the far handle does not appear: ${colourAt(farTip)}")
        view().performMouseInput { release() }
    }

    @Test
    fun aHandleDeadUnderThePointerShows() = uiTest {
        sample.view.handleShow = HandleShow.NEAR
        sample.view.select(Selection.Feature(plate))
        setContent { App(Workspace(sample)) }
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
        setContent { App(Workspace(sample)) }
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
        setContent { App(Workspace(sample)) }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.MOVE_IN[1]}").assertExists()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.MOVE_IN[0]}").assertDoesNotExist()
        onNodeWithTag("$DRAG_HANDLE:${HandleName.MOVE_IN[2]}").assertDoesNotExist()
    }

    private companion object {
        // Within an arrowhead, past the shaft; partway along a shaft; colours this near in red, green and blue together.
        const val HEAD = 0.9
        const val FACE_HEAD = 0.88f
        const val SHAFT = 0.4f
        const val ALIKE = 0.15f
    }
}
