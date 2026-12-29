package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.evaluateExpression
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The move handle brought to a corner (owner reports 191 and 192): an arrow reaches any corner along its axis, on
 * either side of the origin and in line with it; its origin point, dragged onto a corner or clicked and then a corner,
 * goes there in all three axes at once, as one edit.
 */
@OptIn(ExperimentalTestApi::class)
class MoveHandleSnapTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val hole = FeatureId("F3")

    init {
        sample.view.camera = sample.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
    }

    private fun originOf() = (sample.part.feature(hole).definition as ExtrudeFeature).origin

    private fun millimetres(written: String) = assertNotNull(evaluateExpression(written, emptyMap()).valueOrNull()).value

    private fun ComposeUiTest.view() = onNodeWithContentDescription("model view")

    /** Where [point] is in the model view, in its pixels. */
    private fun ComposeUiTest.pixel(point: Vec3): Offset {
        val size = view().fetchSemanticsNode().size
        val at = assertNotNull(sample.view.camera.project(point, size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    /** A click at [at] as a hand makes one: the pointer comes to it, then presses and lets go. */
    private fun ComposeUiTest.clickAt(at: Offset) {
        view().performMouseInput { moveTo(at) }
        waitForIdle()
        view().performMouseInput { click(at) }
    }

    /** Clicks the hole's X arrow, then [corner]. */
    private fun ComposeUiTest.bringXTo(corner: Vec3) {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[0]}").performMouseInput { click(center) }
        waitForIdle()
        assertEquals(HandleName.ORIGIN[0], sample.view.reaching?.handle?.name, "the arrow waits")
        val at = pixel(corner)
        clickAt(at)
        waitForIdle()
    }

    @Test
    fun anArrowReachesACornerInLineWithTheOrigin() = uiTest {
        // The plate's top front corner at x = 0, where the hole's X arrow would bring its origin to nothing.
        bringXTo(Vec3(0.0, 0.0, 20.0))
        assertEquals(0.0, millimetres(originOf()[0]), "to x = 0: ${originOf()}")
        assertEquals(listOf("20 mm", "30 mm"), originOf().drop(1), "only X moves")
        assertNull(sample.view.reaching, "and it stops waiting")
    }

    @Test
    fun anArrowReachesACornerOnTheOtherSideOfTheOrigin() = uiTest {
        sample.add(
            "left",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("-40 mm", "60 mm", "0 mm")),
        )
        // Behind the plate, clear of the panels.
        bringXTo(Vec3(-40.0, 60.0, 10.0))
        assertEquals(-40.0, millimetres(originOf()[0]), "to x = -40 mm: ${originOf()}")
    }

    @Test
    fun theOriginPointDraggedOntoACornerGoesThereInAllThreeAxesAsOneEdit() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN_POINT}").assertExists()
        val (from, corner) = pixel(Vec3(70.0, 20.0, 30.0)) to pixel(Vec3(0.0, 0.0, 20.0))
        view().performMouseInput {
            moveTo(from)
            press()
            repeat(8) { step -> moveTo(from + (corner - from) * ((step + 1) / 8f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        assertEquals(listOf(0.0, 0.0, 20.0), originOf().map(::millimetres), "on the corner, exactly: ${originOf()}")
        sample.undo()
        assertEquals(listOf("70 mm", "20 mm", "30 mm"), originOf(), "one undo takes it back")
    }

    @Test
    fun aRightClickWhileDraggingChangesNothing() = uiTest {
        sample.view.select(Selection.Feature(hole))
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        val (before, steps) = originOf() to sample.historyLength
        val (from, corner) = pixel(Vec3(70.0, 20.0, 30.0)) to pixel(Vec3(0.0, 0.0, 20.0))
        view().performMouseInput {
            moveTo(from)
            press()
            repeat(4) { step -> moveTo(from + (corner - from) * ((step + 1) / 8f), delayMillis = 16) }
            press(MouseButton.Secondary)
            release(MouseButton.Secondary)
            moveBy(Offset(1f, 0f))
            release()
        }
        waitForIdle()
        assertNotEquals(before, originOf(), "the drag went on")
        sample.undo()
        assertEquals(before, originOf(), "one change to undo")
        assertNull(sample.openTool(), "the tool left")
        assertEquals(steps, sample.historyLength, "nothing to undo")
    }

    @Test
    fun aClickOnTheOriginPointThenOnACornerBringsItThere() = uiTest {
        sample.view.select(Selection.Feature(hole))
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN_POINT}").performMouseInput { click(center) }
        waitForIdle()
        assertEquals(3, sample.view.reaching?.together?.size, "all three arrows wait")
        val corner = pixel(Vec3(0.0, 0.0, 20.0))
        clickAt(corner)
        waitForIdle()
        assertEquals(listOf(0.0, 0.0, 20.0), originOf().map(::millimetres), "on the corner: ${originOf()}")
    }
}
