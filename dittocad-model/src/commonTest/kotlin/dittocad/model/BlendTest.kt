package dittocad.model

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.makerOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Fillets and chamfers on edges named by their faces: a blend feature. */
class BlendTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first

    private val topEdge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))

    private fun blended(shape: BlendShape, size: String = "2 mm", part: Part = block) =
        part.adding("round", BlendFeature(listOf(topEdge), size, shape))

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation) = MassProperties.of(evaluation.solids.getValue(BodyId("F1"))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aFilletRoundsTheEdgeBetweenTwoFacesAndAChamferBevelsIt() {
        val whole = 40.0 * 40.0 * 20.0
        val (filleted, fillet) = blended(BlendShape.FILLET)
        val rounded = evaluate(filleted)
        val length = 40.0
        assertNear(whole - (4.0 - PI) * length, volume(rounded), "a 2 mm fillet takes (4 − π) mm² along the edge")
        assertEquals(FeatureOutcome.Done(modified = listOf(BodyId("F1"))), rounded.outcomes[fillet])
        val bevelled = evaluate(blended(BlendShape.CHAMFER).first)
        assertNear(whole - 2.0 * length, volume(bevelled), "a 2 mm chamfer takes 2 mm² along the edge")
    }

    @Test
    fun theFacesABlendMakesAreItsOwn() {
        val (filleted, fillet) = blended(BlendShape.FILLET)
        val faces = evaluate(filleted).solids.getValue(BodyId("F1")).faces
        val made = faces.filter { makerOf(it.name) == fillet }
        assertEquals(1, made.size, "the fillet's face, named ${made.map { it.name }}")
        assertEquals(faces - made.toSet(), faces.filter { makerOf(it.name) == FeatureId("F1") }, "every other face the block's")
    }

    @Test
    fun aBlendAppliesAfterTheCutsBeforeItsPlaceAndFollowsItsSize() {
        val (blendFirst, fillet) = blended(BlendShape.FILLET)
        val slotted = blendFirst.adding(
            "slot",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("10 mm", "10 mm"),
                "-30 mm",
                origin = listOf("15 mm", "10 mm", "25 mm"),
                operation = Operation.Cut(),
            ),
        ).first
        val evaluation = evaluate(slotted)
        assertEquals(fillet, evaluation.order.last(), "blends round what the rest left")
        val larger = evaluate(
            slotted.withParameter("r", "3 mm").updating(fillet) { feature ->
                feature.copy(definition = (feature.definition as BlendFeature).copy(size = "r"))
            },
        )
        assertTrue(volume(larger) < volume(evaluation), "a larger radius, read from a parameter, takes more")
    }

    @Test
    fun aBlendActingOnNothingChangesNothingAndIsNoProblem() {
        // Every pick taken out in its tool is a state passed through, as 0 is for a size: no failure (owner, 2026-11-20).
        val (empty, blend) = block.adding("round", BlendFeature(emptyList(), "2 mm"))
        val evaluation = Evaluator().evaluate(empty)
        assertIs<FeatureOutcome.Done>(evaluation.outcomes[blend])
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(volume(Evaluator().evaluate(block)), volume(evaluation), "the block as it was")
    }

    @Test
    fun aBlendOfSize0ChangesNothingAndIsNoProblem() {
        val solid = volume(Evaluator().evaluate(block))
        BlendShape.entries.forEach { shape ->
            val (flat, blend) = blended(shape, "0 mm")
            val evaluation = Evaluator().evaluate(flat)
            assertIs<FeatureOutcome.Done>(evaluation.outcomes[blend])
            assertEquals(emptyList(), evaluation.problems)
            assertEquals(solid, volume(evaluation), "$shape")
        }
    }

    @Test
    fun anExtrusion0LongMakesNothingAndIsNoProblem() {
        // Where its tool starts, before it is dragged or typed (owner, 2026-11-20).
        val (flat, made) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "0 mm"))
        val evaluation = Evaluator().evaluate(flat)
        assertIs<FeatureOutcome.Done>(evaluation.outcomes[made])
        assertEquals(emptyList(), evaluation.problems)
        assertTrue(evaluation.bodies.isEmpty(), "no volume")
    }

    @Test
    fun savedCornersRoundTripAndAnOmittedChoiceMeansToolAccurate() {
        BlendShape.entries.forEach { shape ->
            val (part, id) = blended(shape)
            val definition = part.feature(id).definition as BlendFeature
            val even = part.updating(id) { it.copy(definition = definition.copy(corner = BlendCorner.EVEN)) }
            val written = DocumentFormat.encode(Document.of(even))
            assertTrue("corner: even" in written)
            assertEquals(even, DocumentFormat.decode(written).parts.single())
            val omitted = DocumentFormat.encode(Document.of(part))
            assertTrue("corner:" !in omitted)
            val reopened = DocumentFormat.decode(omitted).parts.single()
            assertEquals(BlendCorner.TOOL_ACCURATE, (reopened.feature(id).definition as BlendFeature).corner)
            assertEquals(part, reopened)
        }
    }

    @Test
    fun edgesThatAreNotThereAreAProblemAndABlendReadsBackAsWritten() {
        val (missing, blend) = block.adding(
            "round",
            BlendFeature(listOf(EdgeReference(FaceReference("F9.top"), FaceReference("F9.side0"))), "2 mm"),
        )
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(missing).outcomes[blend]).problem
        assertEquals("none of the edges it fillets is there", problem.message)
        val document = blended(BlendShape.CHAMFER, "1.5 mm").first
        assertEquals(document, DocumentFormat.decode(jsonOf(Document.of(document))).parts.single())
        assertTrue("\"blend\"" in jsonOf(Document.of(document)))
    }
}
