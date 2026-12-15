package dittocad.model

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.edgeReferenceOn
import dittocad.model.evaluation.edgesNamedBy
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Where two faces meet along more than one edge, an edge reference names one of them by where it is, the edge's middle
 * in its solid's own coordinates, and a chamfer of it takes that edge alone; without a point, every edge between them.
 */
class EdgeAmongSeveralTest {
    private fun solidOf(part: Part, feature: FeatureId): Body = Evaluator().evaluate(part).let { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.getValue(BodyId(feature.value))
    }

    private fun volumeOf(part: Part, feature: FeatureId) = MassProperties.of(solidOf(part, feature)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    /** A 40 × 30 × 20 block with a slot 10 wide and 5 deep across its top, splitting the top's edges either side of it. */
    private fun slotted(): Pair<Part, FeatureId> {
        val (part, block) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val bounds = solidOf(part, block).bounds
        val (alone, slot) = Part().adding("slot", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "100 mm"), "5 mm"))
        // Where a rectangle stands from its origin, as the slot alone shows: so the slot is laid across the block's middle.
        val from = solidOf(alone, slot).bounds
        val x = bounds.center.x - from.center.x
        val y = bounds.center.y - from.center.y
        val z = bounds.max.z - 5.0 - from.min.z
        return part.adding(
            "slot",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("10 mm", "100 mm"),
                "5 mm",
                origin = listOf("$x mm", "$y mm", "$z mm"),
                operation = Operation.Cut(),
            ),
        ).first to
            block
    }

    @Test
    fun aChamferOfOneEdgeAmongSeveralBetweenTwoFacesTakesThatEdgeAlone() {
        val (part, block) = slotted()
        val solid = solidOf(part, block)
        val top = FaceName("${block.value}.top")
        val (side, pieces) = (0..3).map { FaceName("${block.value}.side$it") }
            .map { it to Blends.edgesBetween(solid, top, it) }.first { it.second.size == 2 }
        val length = { edge: Edge -> edge.startVertex.position.distanceTo(edge.endVertex.position) }
        val picked = pieces.first()
        val located = EdgeReference(
            FaceReference(top.value),
            FaceReference(side.value),
            picked.midpoint.let { listOf(it.x, it.y, it.z) },
        )
        assertEquals(listOf(picked), edgesNamedBy(solid, located), "the point names the one edge")
        val whole = MassProperties.of(solid).volume

        val (one, _) = part.adding("chamfer", BlendFeature(listOf(located), "1 mm", BlendShape.CHAMFER))
        assertNear(whole - length(picked) / 2.0, volumeOf(one, block), "the picked edge alone chamfered")
        assertEquals(one, DocumentFormat.decode(DocumentFormat.encode(Document.of(one))).parts.single(), "reads back as written")

        val pair = EdgeReference(FaceReference(top.value), FaceReference(side.value))
        val (both, _) = part.adding("chamfer", BlendFeature(listOf(pair), "1 mm", BlendShape.CHAMFER))
        assertNear(whole - pieces.sumOf(length) / 2.0, volumeOf(both, block), "every edge between the two faces without a point")
    }

    @Test
    fun aPickedEdgeIsNamedSoItsReferenceTakesThatEdgeAlone() {
        val (part, block) = slotted()
        val solid = solidOf(part, block)
        val top = FaceName("${block.value}.top")
        (0..3).flatMap { Blends.edgesBetween(solid, top, FaceName("${block.value}.side$it")) }.forEach { edge ->
            val reference = assertNotNull(edgeReferenceOn(solid, edge))
            assertEquals(listOf(edge), edgesNamedBy(solid, reference), "$reference names the edge picked")
            assertEquals(
                Blends.edgesBetween(solid, FaceName(reference.first.value), FaceName(reference.second.value)).size > 1,
                reference.near != null,
            )
        }
    }
}
