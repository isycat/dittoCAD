package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.levelFor
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A feature made on the model goes as narrowly into the elements as what it acts on allows, and after every feature its
 * selection depends on: a fillet of one block's edges goes in with that block, not to the bottom of the part, wherever
 * it was asked for; one across blocks of two elements rises to the element holding both; and one on a block a cut
 * outside its element has changed goes where the cut is, after it.
 */
class ScopedPlacementTest {
    private fun block(id: Int, x: Int = 0) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf("$x mm", "0 mm", "0 mm")) to "F$id"

    private fun topEdge(feature: String) = EdgeReference(FaceReference("$feature.side0"), FaceReference("$feature.top"))

    /** Every kind that acts on one block where it stands, picked on block [feature]. */
    private fun kindsOn(feature: String): List<FeatureDefinition> {
        val body = listOf(BodyId(feature))
        return listOf(
            BlendFeature(listOf(topEdge(feature)), "2 mm"),
            BlendFeature(listOf(topEdge(feature)), "2 mm", BlendShape.CHAMFER),
            BlendFeature(emptyList(), "1 mm", bodies = body),
            ShellFeature("2 mm", open = listOf(FaceReference("$feature.top"))),
            DraftFeature(listOf(FaceReference("$feature.side0")), "3 deg"),
            FaceMoveFeature(FaceReference("$feature.side0"), "2 mm"),
            MirrorFeature(FeatureId(feature)),
            ExtrudeFeature(
                ProfileDefinition.Rectangle("4 mm", "4 mm"),
                "20 mm",
                operation = Operation.Cut(TargetScope(TargetMode.LISTED, include = body)),
            ),
        )
    }

    private fun Part.level(definition: FeatureDefinition, asked: ElementId? = null) =
        levelFor(definition, asked, Evaluator().evaluate(this))

    /** The reference case: a plate and a block in one element, the block's top edges filleted with nothing else involved. */
    @Test
    fun aFeatureOnOneChildGoesInWithIt() {
        val (holding, element) = Part().addingElement("element")
        val (plate) = block(1)
        val part = holding.adding("plate", plate, element = element).first.adding("block", block(2, 30).first, element = element).first
        kindsOn("F2").forEach { definition ->
            assertEquals(element, part.level(definition), "$definition, asked at the part's level")
            assertEquals(element, part.level(definition, element), "$definition, asked inside the element")
        }
        val filleted = part.adding("Fillet", kindsOn("F2").first(), element = part.level(kindsOn("F2").first())).first
        val evaluation = Evaluator().evaluate(filleted)
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(listOf("F1", "F2", "F3"), evaluation.order.map { it.value }, "the fillet after the block it rounds")
        assertEquals(element, filleted.features.last().element)
    }

    @Test
    fun aFeatureAcrossChildrenRisesToTheirCommonParent() {
        val (one, outer) = Part().addingElement("outer")
        val (two, left) = one.addingElement("left", outer)
        val (three, right) = two.addingElement("right", outer)
        val part = three.adding("a", block(1).first, element = left).first.adding("b", block(2, 30).first, element = right).first
        val across = BlendFeature(listOf(topEdge("F1"), topEdge("F2")), "2 mm")
        assertEquals(outer, part.level(across), "two siblings: their parent")
        assertEquals(outer, part.level(across, left), "asked inside one of them")
        assertEquals(left, part.level(kindsOn("F1").first()), "one of them: that one")
        val apart = part.adding("c", block(3, 60).first).first
        assertEquals(null, apart.level(BlendFeature(listOf(topEdge("F1"), topEdge("F3")), "2 mm")), "one at the part's level")
    }

    @Test
    fun aFeatureInANestedCompositeGoesToTheInnermostElement() {
        val (one, outer) = Part().addingElement("outer")
        val (two, middle) = one.addingElement("middle", outer)
        val (three, inner) = two.addingElement("inner", middle)
        val part = three.adding("other", block(1).first, element = outer).first.adding("deep", block(2, 30).first, element = inner).first
        kindsOn("F2").forEach { definition ->
            assertEquals(inner, part.level(definition), "$definition, asked at the part's level")
            assertEquals(inner, part.level(definition, outer), "$definition, asked in the outer element")
        }
        assertEquals(outer, part.level(BlendFeature(listOf(topEdge("F1"), topEdge("F2")), "2 mm")))
    }

    /** "If there are other relevant features that happen before it, it needs to come after those." */
    @Test
    fun aFeatureFollowsEveryFeatureThatChangedWhatItActsOn() {
        val (holding, element) = Part().addingElement("element")
        val hole = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "4 mm"),
            "30 mm",
            origin = listOf("8 mm", "8 mm", "-10 mm"),
            operation = Operation.Cut(),
        )
        val part = holding.adding("block", block(1).first, element = element).first.adding("hole", hole).first
        val (onFeature, onBody) = kindsOn("F1").partition { it is MirrorFeature }
        onBody.forEach { definition -> assertEquals(null, part.level(definition, element), "$definition: after the hole") }
        // A mirror of the block's own volume, not of the body the hole has cut, depends on the block alone.
        onFeature.forEach { definition -> assertEquals(element, part.level(definition), "$definition: the block's volume") }
        val fillet = kindsOn("F1").first()
        val filleted = part.adding("Fillet", fillet, element = part.level(fillet)).first
        val evaluation = Evaluator().evaluate(filleted)
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(listOf("F1", "F2", "F3"), evaluation.order.map { it.value }, "the fillet after the hole")
        // A cut that misses the block leaves the fillet in with it.
        val missing = holding.adding("block", block(1).first, element = element).first
            .adding("hole", hole.copy(origin = listOf("100 mm", "0 mm", "-10 mm"))).first
        assertEquals(element, missing.level(fillet))
    }
}
