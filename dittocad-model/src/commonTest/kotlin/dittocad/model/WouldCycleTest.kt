package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.wouldCycle
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An edit that would make a feature read what reads it is found before it is made: every edit respects the dependency graph. */
class WouldCycleTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")
    private val edge = EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0"))

    @Test
    fun aFeatureTakingWhatIsMadeFromItWouldCycle() {
        val (withBlock, _) = Part().adding("block", block)
        val chamfer = BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER)
        val (withFirst, first) = withBlock.adding("first", chamfer)
        // The second rounds the face the first made, so it reads the first.
        val rounded = FaceReference("${first.value}[F1.bottom|F1.side0]")
        val (part, second) = withFirst.adding(
            "second",
            BlendFeature(emptyList(), "1 mm", BlendShape.FILLET, faces = listOf(rounded)),
        )
        val blend = part.feature(first).definition as BlendFeature
        val made = FaceReference("${second.value}[${first.value}[F1.bottom|F1.side0]|F1.top]")
        assertTrue(part.wouldCycle(first, blend.copy(faces = listOf(made))), "the first taking a face the second made")
        assertFalse(
            part.wouldCycle(first, blend.copy(faces = listOf(FaceReference("F1.top")))),
            "the block's own face reads only the block",
        )
        assertFalse(part.wouldCycle(second, blend.copy(bodies = listOf(BodyId("F1")))), "the second may take the whole block")
    }
}
