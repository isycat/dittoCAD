package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Every feature takes the one standard remove: a reference taken away, the feature gone with its last (report 364). */
class WithoutReferenceTest {
    private val top = FaceReference("F1.top")
    private val side = FaceReference("F1.side0")
    private val edge = EdgeReference(top, side)
    private val other = EdgeReference(side, FaceReference("F1.side1"))

    @Test
    fun blendLosesOneEdgeAndGoesWithItsLast() {
        val blend = BlendFeature(listOf(edge, other), "2 mm")
        assertEquals(BlendFeature(listOf(other), "2 mm"), blend.without(FeatureReference.Edge(edge)))
        assertNull(BlendFeature(listOf(edge), "2 mm").without(FeatureReference.Edge(edge)))
    }

    @Test
    fun blendOfABodyStaysWhenItsEdgesGo() {
        val blend = BlendFeature(listOf(edge), "2 mm", bodies = listOf(BodyId("F1")))
        assertEquals(blend.copy(edges = emptyList()), blend.without(FeatureReference.Edge(edge)))
    }

    @Test
    fun shellLosesAnOpenFaceAndGoesWithItsLast() {
        val shell = ShellFeature("2 mm", open = listOf(top, side))
        assertEquals(ShellFeature("2 mm", open = listOf(side)), shell.without(FeatureReference.Face(top)))
        assertNull(ShellFeature("2 mm", open = listOf(top)).without(FeatureReference.Face(top)))
    }

    @Test
    fun draftLosesAFaceAndGoesWithItsLast() {
        val draft = DraftFeature(listOf(top, side))
        assertEquals(DraftFeature(listOf(side)), draft.without(FeatureReference.Face(top)))
        assertNull(DraftFeature(listOf(top)).without(FeatureReference.Face(top)))
    }

    @Test
    fun pressPullGoesWithItsOneFace() {
        val move = FaceMoveFeature(top, "3 mm")
        assertNull(move.without(FeatureReference.Face(top)))
        assertSame(move, move.without(FeatureReference.Face(side)))
    }

    @Test
    fun aFeatureWithoutReferencesStaysItself() {
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
        assertSame(block, block.without(FeatureReference.Face(top)))
    }
}
