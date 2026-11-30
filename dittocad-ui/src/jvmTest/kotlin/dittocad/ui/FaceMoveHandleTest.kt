package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * Any flat face drags along its normal (owner reports 4b, 263 and 281): a face its maker's size moves keeps that size's
 * handle; any other moves its own place, held by its maker, adding nothing (report 166), as one edit a drag.
 */
class FaceMoveHandleTest {
    // The block's height set by a parameter of the part: no number of its script moves its top.
    private val sample = Session(sampleWithRisingBlock(), SampleModel.TITLE)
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

    private fun faceMoves() = sample.part.features.filter { it.definition is FaceMoveFeature }

    @Test
    fun aFaceItsMakersSizeMovesAloneKeepsThatSizesHandle() {
        // The plate's front, which nothing after the plate touched: the plate's own size.
        val front = sample.scene.faces.first { it.body == "F1" && it.face.name.value == "F1.side0" }
        val (key, handle) = handleOf(front)
        assertEquals(plate, key, "the plate's own size")
        drag(key, handle, 1.0)
        assertEquals(emptyList(), faceMoves(), "no face move is added")
    }

    @Test
    fun anyOtherFlatFaceMovesItsOwnPlaceAndDraggingItAgainChangesThatPlace() {
        val top = topOf(block)
        val high = top.face.edges.maxOf { it.startVertex.position.z }
        val (key, handle) = handleOf(top)
        assertEquals(null, key, "no feature's size moves it")
        assertEquals(0.0, handle.length, "the face stands where it was made")
        assertEquals(HandleName.DISTANCE, handle.name, "the face's own place")
        drag(key, handle, 5.0)
        assertEquals(emptyList(), faceMoves(), "a face moved is no element (report 166)")
        val still = assertIs<Selection.Faces>(sample.view.selection, "the face stays picked as it moves").faces.single()
        assertEquals(top.face.name, still.face.name, "the same face, moved, its name kept: nothing added, nothing cut")
        drag(key, handle, 8.0)
        // The moved face, picked again, drags from where it now stands.
        val (again, pulled) = handleOf(sample.scene.faces.first { it.body == still.body && it.face.name == still.face.name })
        assertEquals(8.0, pulled.length, 1e-9)
        drag(again, pulled, 2.0)
        assertEquals(emptyList(), faceMoves(), "still no element")
        assertEquals(1, sample.part.feature(block).faceLocations.size, "one place, held by the block")
        val moved = sample.scene.faces.first { it.body == still.body && it.face.name == still.face.name }
        assertEquals(high + 10.0, moved.face.edges.maxOf { it.startVertex.position.z }, 1e-9)
    }
}
