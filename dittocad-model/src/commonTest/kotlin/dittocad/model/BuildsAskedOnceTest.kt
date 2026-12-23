package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.Builds
import dittocad.model.evaluation.HowBuilt
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a feature reads is gone through once, however many features come before it. */
class BuildsAskedOnceTest {
    private fun blend(id: Int, face: String) =
        Feature(FeatureId("F$id"), "Fillet $id", BlendFeature(listOf(EdgeReference(FaceReference(face), FaceReference("F1/side"))), "1 mm"))

    private fun move(id: Int, face: String) = Feature(FeatureId("F$id"), "Move $id", FaceMoveFeature(FaceReference(face), "1 mm"))

    private fun askedOf(fillets: Int): Int {
        val reader = blend(fillets + 4, "F1/top")
        val moves = listOf(move(2, "F1/top"), move(3, "F1/bottom"))
        val part = Part(features = moves + List(fillets) { blend(it + 4, "F1/other$it") } + reader)
        var asked = 0
        val drawn = { _: Feature -> listOf(FeatureId("F4")).also { asked++ } }
        val built = HowBuilt(part, drawn)
        val told = part.features.associate { it.id to built.on(reader, it.id) }
        assertEquals(Builds.READS_MOVED, told[FeatureId("F2")])
        assertEquals(Builds.COMES_AFTER, told[FeatureId("F3")])
        assertEquals(Builds.DRAWN_ON, told[FeatureId("F4")])
        assertEquals(Builds.COMES_AFTER, told[FeatureId("F5")])
        return asked
    }

    @Test
    fun aFeatureIsReadOnceForAllItComesAfter() {
        assertEquals(1, askedOf(10))
        assertEquals(1, askedOf(1000))
    }
}
