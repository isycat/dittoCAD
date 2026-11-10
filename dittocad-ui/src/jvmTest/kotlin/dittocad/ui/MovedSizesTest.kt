package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.FeatureId
import dittocad.viewport.Annotation
import dittocad.viewport.Picking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A volume's size dragged by its text to where it reads best, kept with its feature so it stays there. */
@OptIn(ExperimentalTestApi::class)
class MovedSizesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val plate = FeatureId("F1")

    private fun aim() = sample.view.shown.let { Aim(it, Picking(it), sample.view.camera, WIDTH to HEIGHT, SNAP) }

    private fun distance(aim: Aim) =
        drivenSizes(sample.part.feature(plate), sample.evaluation.parameters.inScope, aim.camera).first { it.label == "Distance" }

    @Test
    fun aVolumesSizeDraggedByItsTextStaysWhereItWasPutAndOneUndoPutsItBack() {
        val aim = aim()
        val before = sample.part.feature(plate).definition
        val moved = sample.movable(sample.part.feature(plate), distance(aim), aim)
        val move = assertNotNull(moved.move, "every size of a volume can be dragged")
        move.start()
        move.to(Offset(DRAG_X, DRAG_Y))
        move.to(Offset(TO_X, TO_Y))
        move.end()
        assertTrue("Distance" in sample.part.feature(plate).sizesAt, "kept with the plate")
        val again = sample.movable(sample.part.feature(plate), distance(aim), aim)
        val label = assertNotNull((again.annotation as Annotation.Span).label, "shown where it was put")
        val pixel = assertNotNull(aim.camera.project(label, WIDTH, HEIGHT)).pixel
        assertEquals(TO_X.toDouble(), pixel.x, 1e-6)
        assertEquals(TO_Y.toDouble(), pixel.y, 1e-6)
        assertEquals(before, sample.part.feature(plate).definition, "nothing the plate makes changed")
        sample.undo()
        assertTrue(sample.part.feature(plate).sizesAt.isEmpty(), "the whole drag is one undo")
    }

    @Test
    fun aSizesTextIsDraggedOnTheModel() = runComposeUiTest {
        val workspace = Workspace(sample)
        setContent { App(workspace) }
        sample.view.select(Selection.Feature(plate))
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:Distance").performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(0f, -STEP)) }
            up()
        }
        waitForIdle()
        assertTrue("Distance" in sample.part.feature(plate).sizesAt, "dragged by its text, and kept")
        onNodeWithTag("$DRIVEN_SIZE:Distance").assertExists()
    }

    private companion object {
        const val STEPS = 6
        const val STEP = 12f
        const val WIDTH = 1200
        const val HEIGHT = 800
        const val SNAP = 10f
        const val DRAG_X = 280f
        const val DRAG_Y = 240f
        const val TO_X = 300f
        const val TO_Y = 200f
    }
}
