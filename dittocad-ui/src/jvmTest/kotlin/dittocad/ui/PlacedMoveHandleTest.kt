package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One move handle for everything placed (owner reports 180, 185, 208): a code volume's origin, an element's and a part's,
 * each dragged the same way, as one edit that one undo takes back; what it holds goes with it.
 */
@OptIn(ExperimentalTestApi::class)
class PlacedMoveHandleTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val block = FeatureId("F2")

    private fun boundsOf(feature: FeatureId) = sample.evaluation.bodies.filterKeys { it.creator == feature }.values.single().bounds

    /** Drags the move handle's X arrow 60 pixels to the right, in one press, and applies the move tool it opened. */
    private fun ComposeUiTest.dragX() {
        onNodeWithTag("$DRAG_HANDLE:${HandleName.ORIGIN[0]}").performMouseInput {
            moveTo(center)
            press()
            repeat(6) { moveBy(Offset(10f, 0f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        sample.applyMove()
        waitForIdle()
    }

    private fun millimetres(written: String) = written.removeSuffix(" mm").toDouble()

    @Test
    fun aCodeVolumeStandsAtItsOriginAndItsMoveHandleMovesItAsOneEdit() = uiTest {
        val before = boundsOf(block)
        val handles = sample.scriptHandlesOf(block)
        sample.view.select(Selection.Feature(block))
        setContent { App(Workspace(sample)) }
        dragX()
        val origin = (sample.part.feature(block).definition as CodeFeature).origin
        val x = millimetres(origin[0])
        assertTrue(x > 0.0, "dragged to the right, X grows: $origin")
        assertEquals(listOf("0 mm", "0 mm"), origin.drop(1), "only X moves")
        assertEquals(before.min + Vec3(x, 0.0, 0.0), boundsOf(block).min, "what the script makes moves as it is")
        assertEquals(handles.map { it.at + Vec3(x, 0.0, 0.0) }, sample.scriptHandlesOf(block).map { it.at }, "its own handles with it")
        assertEquals("Move block", sample.undoSteps.first())
        sample.undo()
        assertEquals(before, boundsOf(block), "one undo takes the whole drag back")
    }

    @Test
    fun anElementsMoveHandleMovesAllItHolds() = uiTest {
        sample.makeElementOf(block)
        val element = (sample.view.selection as Selection.Element).id
        val before = boundsOf(block)
        setContent { App(Workspace(sample)) }
        dragX()
        val x = millimetres(sample.part.element(element).origin[0])
        assertTrue(x > 0.0, "the element's origin moved: ${sample.part.element(element).origin}")
        assertEquals(before.min + Vec3(x, 0.0, 0.0), boundsOf(block).min, "what it holds moves with it")
        val arrows = handlesShown(sample)?.second.orEmpty()
        assertEquals(listOf(Vec3(x, 0.0, 0.0)), arrows.map { it.at }.distinct(), "the handle stands on the element's origin")
        // Opened in place, the volume's own move handle stands where the element put it.
        sample.view.select(Selection.Feature(block))
        assertEquals(
            listOf(Vec3(x, 0.0, 0.0)),
            handlesShown(sample)?.second.orEmpty().filter {
                it.gizmoAxis != null
            }.map { it.at }.distinct(),
        )
    }

    @Test
    fun aPartsMoveHandleMovesItAmongTheDocumentsParts() = uiTest {
        val before = boundsOf(block)
        sample.view.select(Selection.Part(sample.active))
        setContent { App(Workspace(sample)) }
        dragX()
        val x = millimetres(sample.part.origin[0])
        assertTrue(x > 0.0, "the part's origin moved: ${sample.part.origin}")
        assertEquals(before.min + Vec3(x, 0.0, 0.0), boundsOf(block).min, "everything in it moves with it")
        assertEquals("Move ${sample.part.name}", sample.undoSteps.first())
    }
}
