package dittocad.model

import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.locatingFace
import dittocad.model.document.locationsHeld
import dittocad.model.document.rotatingFace
import dittocad.model.document.rotationsHeld
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face adjusted again, about the same axis or to a new place, sets the adjustment it has rather than adding another:
 * one rotation per axis however the axis was picked, one location per face. Rotations about different axes stay apart,
 * as two of them are not one rotation.
 */
class FaceAdjustmentMergeTest {
    private val top = FaceReference("F1.top")
    private val side = FaceReference("F1.side0")
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
    private val maker = FeatureId("F1")

    private fun Part.rotations() = feature(maker).rotationsHeld

    @Test
    fun anEdgePickedByItsFacesInEitherOrderIsOneAxis() {
        val once = block.rotatingFace(FaceRotation(top, RotationAxis.Edge(EdgeReference(top, side)), "10 deg"), null)
        val twice = once.rotatingFace(FaceRotation(top, RotationAxis.Edge(EdgeReference(side, top)), "15 deg"), null)
        assertEquals(
            listOf(FaceRotation(top, RotationAxis.Edge(EdgeReference(top, side)), "15 deg")),
            twice.rotations(),
            "one rotation, its axis as first picked, its angle the new one",
        )
    }

    @Test
    fun aFixedLineTakenAtAnotherPointAlongItIsOneAxis() {
        val first = RotationAxis.Fixed(listOf(0.0, 15.0, 20.0), listOf(1.0, 0.0, 0.0))
        // The same line, its point further along and its numbers off in the last place, as a second drag writes it.
        val again = RotationAxis.Fixed(listOf(12.5, 15.000000000000002, 20.0), listOf(0.9999999999999999, 1e-17, 0.0))
        val twice = block.rotatingFace(FaceRotation(top, first, "5 deg"), null).rotatingFace(FaceRotation(top, again, "8 deg"), null)
        assertEquals(listOf(FaceRotation(top, first, "8 deg")), twice.rotations())
    }

    @Test
    fun differentAxesKeepTheirOwnRotations() {
        val edge = RotationAxis.Edge(EdgeReference(top, side))
        val own = RotationAxis.OwnAxis(top, 0)
        val twice = block.rotatingFace(FaceRotation(top, edge, "10 deg"), null).rotatingFace(FaceRotation(top, own, "5 deg"), null)
        assertEquals(listOf(edge, own), twice.rotations().map { it.about })
        val parallel = RotationAxis.Fixed(listOf(0.0, 0.0, 20.0), listOf(1.0, 0.0, 0.0))
        val apart = RotationAxis.Fixed(listOf(0.0, 1.0, 20.0), listOf(1.0, 0.0, 0.0))
        val lines = block.rotatingFace(FaceRotation(top, parallel, "3 deg"), null).rotatingFace(FaceRotation(top, apart, "4 deg"), null)
        assertEquals(2, lines.rotations().size, "parallel lines apart are two axes")
    }

    @Test
    fun aFaceLocatedAgainHasOneLocation() {
        val once = block.locatingFace(FaceLocation(top, listOf("0 mm", "0 mm", "5 mm")), null)
        val twice = once.locatingFace(FaceLocation(top, listOf("0 mm", "0 mm", "7 mm")), null)
        assertEquals(listOf(FaceLocation(top, listOf("0 mm", "0 mm", "7 mm"))), twice.feature(maker).locationsHeld)
    }
}
