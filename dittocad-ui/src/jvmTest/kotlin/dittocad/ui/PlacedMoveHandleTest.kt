package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.CodeFeature
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.instancingPart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One move handle for everything placed (owner reports 180, 185, 208): a code volume's origin, an element's location and
 * a part's, each dragged the same way, as one edit that one undo takes back; what it holds goes with it.
 */
@OptIn(ExperimentalTestApi::class)
class PlacedMoveHandleTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val block = FeatureId("F2")

    private fun boundsOf(feature: FeatureId) = sample.evaluation.bodies.filterKeys { it.creator == feature }.values.single().bounds

    /** Drags the move handle's X arrow 60 pixels to the right, in one press, and applies the move tool it opened. */
    private fun ComposeUiTest.dragX(name: String) {
        onNodeWithTag("$DRAG_HANDLE:$name").performMouseInput {
            moveTo(center)
            press()
            repeat(6) { moveBy(Offset(10f, 0f), delayMillis = 16) }
            release()
        }
        waitForIdle()
        sample.applyMove()
        waitForIdle()
    }

    @Test
    fun aCodeVolumesMoveHandleSetsItsLocationAndMovesItAsOneEdit() {
        val before = boundsOf(block)
        val handles = sample.scriptHandlesOf(block)
        sample.view.select(Selection.Feature(block))
        val (key, shown) = checkNotNull(handlesShown(sample))
        val arrow = shown.single { it.name == HandleName.LOCATION[0] }
        sample.beginGesture()
        sample.dragTo(key, checkNotNull(arrow.drag(arrow.length + 20.0)))
        sample.endGesture()
        assertEquals(before.min + Vec3(20.0, 0.0, 0.0), boundsOf(block).min, "what the script makes moves as it is")
        assertEquals(
            listOf("0 mm", "0 mm", "0 mm"),
            (sample.part.feature(block).definition as CodeFeature).origin,
            "its script's zero as it was",
        )
        assertEquals(handles.map { it.at + Vec3(20.0, 0.0, 0.0) }, sample.scriptHandlesOf(block).map { it.at }, "its own handles with it")
        sample.undo()
        assertEquals(before, boundsOf(block), "one undo takes the whole drag back")
    }

    /**
     * Ids are a part's own: another part listed first, with a feature of the same id inside an element of an id the part
     * opened has too, moves neither the handle of the part opened's own feature, how its numbers place what it makes, nor where a move
     * writes it stands.
     */
    @Test
    fun aVolumesHandleStandsByItsOwnPartsElementsNotThoseOfAnotherWithTheSameIds() {
        // The part opened has an element of the same id too, moved, holding none of it.
        val held = ElementId("E9")
        val moved = Element(held, "Moved", location = listOf("50 mm", "20 mm", "0 mm"))
        val own = SampleModel.document().let { it.copy(elements = it.elements + moved) }
        val alone = Session(own, SampleModel.TITLE)
        val other = own.copy(id = PartId("P9"), name = "Other", features = own.features.map { it.copy(element = held) })
        val beside = Session(alone.document.copy(parts = listOf(other) + alone.document.parts), SampleModel.TITLE)
        beside.view.enterPart(own.id)
        assertEquals(own.id, beside.active)
        assertEquals(alone.handleOf(Mover.Volume(block)), beside.handleOf(Mover.Volume(block)), "where its handle stands")
        assertEquals(alone.ownMotionOf(block), beside.ownMotionOf(block), "how its own numbers place what it makes")
        val by = Transform.translation(Vec3(10.0, 0.0, 0.0))
        val movedAlone = alone.moving(alone.document, listOf(Mover.Volume(block)), by).partsById.getValue(own.id).feature(block)
        val movedBeside = beside.moving(beside.document, listOf(Mover.Volume(block)), by).partsById.getValue(own.id).feature(block)
        assertEquals(movedAlone.location, movedBeside.location, "the location a move writes")
    }

    @Test
    fun anElementsMoveHandleSetsItsLocationAndMovesAllItHolds() = uiTest {
        // The plate, whose middle stands clear of the panels beside the view, where a press reaches its handle.
        val plate = FeatureId("F1")
        sample.makeElementOf(plate)
        val element = (sample.view.selection as Selection.Element).id
        val before = boundsOf(plate)
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        dragX(HandleName.LOCATION[0])
        val x = boundsOf(plate).minX - before.minX
        assertTrue(x > 0.0, "what it holds moved along X: $x")
        assertEquals(before.min + Vec3(x, 0.0, 0.0), boundsOf(plate).min, "only along X")
        val origin = sample.part.element(element).origin
        assertEquals(
            sample.handleOf(Mover.Element(element)),
            handlesShown(sample)?.second.orEmpty().map {
                it.at
            }.distinct().single(),
            "the handle on its origin",
        )
        sample.undo()
        assertEquals(before, boundsOf(plate), "one undo takes it back")
        assertTrue(origin.isNotEmpty())
    }

    /**
     * An instance moves on its own. A part with two instances: one moved, the other stays where it stood.
     */
    @Test
    fun anInstanceOfAPartMovesOnItsOwn() {
        val first = sample.document.parts.first().id
        val (two, one) = sample.document.instancingPart(first, "one", Transform.translation(Vec3(200.0, 0.0, 0.0)))
        val (three, other) = two.instancingPart(first, "other", Transform.translation(Vec3(0.0, 200.0, 0.0)))
        val session = Session(three, "instances")
        val otherBefore = Joining.placementOf(session.document, other)
        val oneBefore = Joining.placementOf(session.document, one)
        session.dragTo(null, listOf(Change(Target.Location(Mover.Part(one), 2), "50 mm")))
        assertEquals(50.0, Joining.placementOf(session.document, one).translation.z, 1e-9, "the one moved")
        assertEquals(oneBefore.translation.x, Joining.placementOf(session.document, one).translation.x, 1e-9)
        assertEquals(otherBefore, Joining.placementOf(session.document, other), "the other stays where it stood")
    }
}
