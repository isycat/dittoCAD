package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * Any flat face drags along its normal (owner reports 4b and 263): a face its maker's size moves alone keeps that size's
 * handle; any other adds a press-pull of it, and dragging it again changes that press-pull, as one edit a drag.
 */
class PressPullHandleTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val plate = FeatureId("F1")
    private val block = FeatureId("F2")

    /** The flat face of [maker]'s whose outward normal is +Z, the top. */
    private fun topOf(maker: FeatureId): FaceKey = sample.scene.faces.first { face ->
        makerOf(face.face.name) == maker && face.face.surface is Plane &&
            face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
    }

    private fun handleOf(face: FaceKey): Pair<FeatureId?, Handle> {
        sample.view.select(face)
        val (key, handles) = assertNotNull(handlesShown(sample), "the face has a handle")
        return key to handles.single()
    }

    private fun drag(key: FeatureId?, handle: Handle, by: Double) = sample.dragTo(key, checkNotNull(handle.drag(handle.length + by)))

    private fun pressPulls() = sample.part.features.filter { it.definition is FeatureDefinition.PressPull }

    @Test
    fun aFaceItsMakersSizeMovesAloneKeepsThatSizesHandle() {
        val (key, handle) = handleOf(topOf(plate))
        assertEquals(plate, key, "the plate's own size")
        // The plate's thickness, a parameter here: dragged, the parameter changes, and no press-pull is added.
        assertIs<Target.Parameter>((handle.moves as Moves.Numbers).terms.single().number)
        drag(key, handle, 1.0)
        assertEquals(emptyList(), pressPulls())
    }

    @Test
    fun anyOtherFlatFaceAddsAPressPullAndDraggingItAgainChangesThatOne() {
        val top = topOf(block)
        val (key, handle) = handleOf(top)
        assertEquals(null, key, "no feature's size moves it")
        assertEquals(0.0, handle.length, "a new press-pull starts from where the face is")
        drag(key, handle, 5.0)
        val added = pressPulls().single()
        assertEquals("5 mm", (added.definition as FeatureDefinition.PressPull).distance)
        val still = assertIs<Selection.Faces>(sample.view.selection, "the face stays picked as it moves").faces.single()
        assertEquals(added.id, makerOf(still.face.name), "now the press-pull's end")
        drag(key, handle, 8.0)
        assertEquals(listOf("8 mm"), pressPulls().map { (it.definition as FeatureDefinition.PressPull).distance }, "the same one, changed")
        // Its moved face, picked again, drags that press-pull's distance.
        val moved = sample.scene.faces.first {
            makerOf(it.face.name) == added.id && it.face.surface is Plane &&
                it.face.normalAt(it.face.edges.first().startVertex.position).z > 0.99
        }
        val (again, pulled) = handleOf(moved)
        assertEquals(8.0, pulled.length, 1e-9)
        drag(again, pulled, 2.0)
        assertEquals(listOf("10 mm"), pressPulls().map { (it.definition as FeatureDefinition.PressPull).distance }, "no second press-pull")
        // The press-pull selected shows the same handle, on the face it moved.
        sample.view.select(Selection.Feature(added.id))
        val (feature, handles) = assertNotNull(handlesShown(sample))
        assertEquals(added.id, feature)
        assertEquals(listOf(10.0), handles.filter { it.name == HandleName.DISTANCE }.map { it.length })
    }
}
