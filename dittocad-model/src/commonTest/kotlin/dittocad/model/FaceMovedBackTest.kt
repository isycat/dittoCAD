package dittocad.model

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.locatingFace
import dittocad.model.document.locatingIn
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face moved back to where it was holds no move (owner, 2026-11-26: a face edit of 0, 0, 0 kept is bloat; we keep the
 * current state, not its history): its location is taken away, and an extension or cut of the face alone, made only to
 * hold it, goes with it.
 */
class FaceMovedBackTest {
    private val top = FaceReference("F1/top")
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
    private fun at(z: String) = FaceLocation(top, listOf("0 mm", "0 mm", z))

    // The top's location held by an extension of the top alone, as where something after the block reads the top.
    private val held = block.adding("extend", FaceMoveFeature(top, "0 mm", locations = listOf(at("5 mm")))).first

    @Test
    fun aMakerMovedBackHoldsNoLocation() {
        val moved = block.locatingFace(at("5 mm"), null)
        assertEquals(listOf(at("5 mm")), moved.features.single().faceLocations)
        assertEquals(emptyList(), moved.locatingFace(at("0 mm"), null).features.single().faceLocations)
    }

    @Test
    fun anExtensionOfTheFaceAloneMovedBackIsTakenAway() {
        assertEquals(block.features, held.locatingFace(at("0 mm"), null).features, "dragged back")
        val extension = held.features.last().id
        assertEquals(block.features, held.locatingIn(extension, listOf(at("0 mm"))).features, "typed back to nothing")
        assertEquals(block.features, held.locatingIn(extension, emptyList()).features, "its location deleted")
    }

    @Test
    fun anExtensionThatStillMovesItsFaceIsKept() {
        val pulled = block.adding("extend", FaceMoveFeature(top, "3 mm", locations = listOf(at("5 mm")))).first
        val back = pulled.locatingIn(pulled.features.last().id, listOf(at("0 mm")))
        assertEquals(2, back.features.size)
        assertEquals(emptyList(), (back.features.last().definition as FaceMoveFeature).locations)
    }
}
