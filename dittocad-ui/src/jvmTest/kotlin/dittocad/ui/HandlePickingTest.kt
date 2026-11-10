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
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import dittocad.kernel.math.Vec3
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
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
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
        return screen.at + screen.along * (with(density) { FACE_ARROW.toPx() } * along)
    }

    /** The colour at [at] in the model view, as everything over the model draws it. */
    private fun ComposeUiTest.colourAt(at: Offset): Color {
        val corner = view().fetchSemanticsNode().boundsInRoot.topLeft
        return onRoot().captureToImage().toPixelMap()[(corner.x + at.x).roundToInt(), (corner.y + at.y).roundToInt()]
    }

    private fun alike(a: Color, b: Color) = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue) < ALIKE

    private fun originOf(id: FeatureId) = (sample.part.feature(id).definition as FeatureDefinition.Extrude).origin

    private fun faceHandles() = assertNotNull(handlesShown(sample)).second.filter { it.gizmoAxis == null }

    @Test
    fun nearThePointerTheMoveHandleFadesInAsOneAndIsUnseenFarFromIt() = runComposeUiTest {
        sample.view.handleShow = HandleShow.NEAR
        sample.view.select(Selection.Feature(hole))
        setContent { App(Workspace(sample)) }
        val onX = onArrow(0, 0.6)
        // Far from the pointer it is not drawn: what is there is what the model view shows without it.
        view().performMouseInput { moveTo(Offset(5f, 5f)) }
        waitForIdle()
        val unseen = colourAt(onX)
        sample.view.handleShow = HandleShow.ALWAYS
        waitForIdle()
        val drawn = colourAt(onX)
        assertTrue(!alike(unseen, drawn), "the arrow is drawn always ($drawn) and not far from the pointer ($unseen)")
        // The pointer near its origin, the whole move handle shows, its X arrow too.
        sample.view.handleShow = HandleShow.NEAR
        view().performMouseInput { moveTo(onArrow(1, 0.1)) }
        waitForIdle()
        assertTrue(alike(drawn, colourAt(onX)), "near any part of it, all of it shows")
    }

    @Test
    fun pointingAtWhatIsSelectedShowsItsMoveHandleHoweverFarItsOriginStands() = runComposeUiTest {
        // The block's script's zero, its origin, stands at the plate's corner, away from the block (owner report 273).
        val block = FeatureId("F2")
        sample.view.handleShow = HandleShow.NEAR
        sample.view.select(Selection.Feature(block))
        setContent { App(Workspace(sample)) }
        val arrow = originHandlesOf(sample.part.feature(block), sample.evaluation.parameters.inScope)[0]
        val size = size()
        val reach = assertNotNull(gizmoReach(arrow, sample.view.camera, size.width, size.height, with(density) { GIZMO_LENGTH.toPx() }))
        val onX = pixel(arrow.at + arrow.direction * (reach * 0.6))
        view().performMouseInput { moveTo(Offset(5f, 5f)) }
        waitForIdle()
        val away = colourAt(onX)
        // On the block's top, far from the origin.
        view().performMouseInput { moveTo(pixel(Vec3(90.0, 20.0, 20.0))) }
        waitForIdle()
        assertTrue(!alike(away, colourAt(onX)), "pointing at the block shows its move handle: ${colourAt(onX)} against $away")
    }

    @Test
    fun aPressAnywhereOnAnArrowTakesItBeforeWhateverIsThereItsHeadIncluded() = runComposeUiTest {
        sample.view.select(Selection.Feature(hole))
        setContent { App(Workspace(sample)) }
        val head = onArrow(0, HEAD)
        view().performMouseInput { click(head) }
        waitForIdle()
        assertEquals(HandleName.ORIGIN[0], sample.view.reaching?.handle?.name, "a click on its head takes the arrow")
        assertEquals(Selection.Feature(hole), sample.view.selection, "and picks nothing under it")
    }

    @Test
    fun theHandleUnderThePointerLightsWholeTheMoveHandlesAndAFacesAlike() = runComposeUiTest {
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
    fun whileOneHandleIsDraggedTheOthersStayAsTheyWere() = runComposeUiTest {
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
    fun aHandleDeadUnderThePointerShows() = runComposeUiTest {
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
    fun aSquareOfTheMoveHandleMovesTheOriginInItsPlaneAsOneEdit() = runComposeUiTest {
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
    fun aSquareSeenEdgeOnIsPutAway() = runComposeUiTest {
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
