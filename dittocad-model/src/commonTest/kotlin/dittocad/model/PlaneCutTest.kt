package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A volume cut by a construction plane, one side kept (owner report 230): volumes and faces exact. */
class PlaneCutTest {
    /** A 40 x 20 x 10 block from the origin. */
    private val block = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")

    /** The YZ plane moved 10 mm along X: its normal is +X. */
    private val atTen = FeatureDefinition.Construction(Datum.Plane(SketchPlane.YZ, listOf("10 mm", "0 mm", "0 mm")))

    private fun cut(vararg features: FeatureDefinition, flipped: Boolean = false): Pair<Part, FeatureId> {
        val part = features.foldIndexed(Part()) { index, part, definition -> part.adding("f$index", definition).first }
        return part.adding("cut", FeatureDefinition.PlaneCut(FeatureId("F${features.size}"), flipped))
    }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation, body: String) = MassProperties.of(evaluation.bodies.getValue(BodyId(body))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun whatLiesInFrontOfThePlaneIsCutAwayAndFlippedWhatLiesBehind() {
        val (part, plane) = cut(block, atTen)
        val kept = evaluate(part)
        assertNear(10.0 * 20.0 * 10.0, volume(kept, "F1"), "the block behind x = 10")
        assertNear(10.0, kept.bodies.getValue(BodyId("F1")).bounds.max.x, "cut on the plane")
        val faces = kept.bodies.getValue(BodyId("F1")).faces.map { it.name.value }
        assertTrue(faces.any { it.startsWith("${plane.value}.") }, "the cut face is named after the cut: $faces")
        assertEquals(listOf(BodyId("F1")), assertIs<FeatureOutcome.Done>(kept.outcomes[plane]).modified)
        val other = evaluate(cut(block, atTen, flipped = true).first)
        assertNear(30.0 * 20.0 * 10.0, volume(other, "F1"), "flipped, the block in front of x = 10")
        assertNear(10.0, other.bodies.getValue(BodyId("F1")).bounds.min.x, "cut on the plane")
    }

    @Test
    fun aSlantedPlaneCutsACubeAlongItsDiagonalExactly() {
        val cube = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        // Through (10, 0, 0), (10, 10, 0) and (0, 0, 10): the plane x + z = 10, its normal (1, 0, 1) away from the origin.
        val slant = FeatureDefinition.Construction(
            Datum.ThroughPoints(
                listOf(listOf("10 mm", "0 mm", "0 mm"), listOf("10 mm", "10 mm", "0 mm"), listOf("0 mm", "0 mm", "10 mm")),
            ),
        )
        assertNear(500.0, volume(evaluate(cut(cube, slant).first), "F1"), "half the cube, a prism")
    }

    @Test
    fun aBodyWhollyInFrontIsUsedUpAndOneWhollyBehindIsLeftAlone() {
        val far = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm", origin = listOf("20 mm", "0 mm", "20 mm"))
        val near = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm", origin = listOf("0 mm", "0 mm", "20 mm"))
        val (part, plane) = cut(block, far, near, atTen)
        val evaluation = evaluate(part)
        assertEquals(setOf(BodyId("F1"), BodyId("F3")), evaluation.bodies.keys, "the far one cut away whole")
        assertNear(125.0, volume(evaluation, "F3"), "the near one untouched")
        val done = assertIs<FeatureOutcome.Done>(evaluation.outcomes[plane])
        assertEquals(listOf(BodyId("F2")), done.removed)
        val listed = Part().adding("block", block).first.adding("far", far).first.adding("plane", atTen).first
            .adding(
                "cut",
                FeatureDefinition.PlaneCut(
                    FeatureId("F3"),
                    operation = Operation.Cut(TargetScope(TargetMode.LISTED, include = listOf(BodyId("F1")))),
                ),
            )
            .first
        assertEquals(setOf(BodyId("F1"), BodyId("F2")), evaluate(listed).bodies.keys, "a listed target alone is cut")
    }

    @Test
    fun aPlaneThatIsNotThereIsAProblemAndACutByAPlaneReadsBackAsWritten() {
        val (part, plane) = Part().adding("block", block).first.adding("cut", FeatureDefinition.PlaneCut(FeatureId("F9")))
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(part).outcomes[plane]).problem
        assertTrue("F9 it cuts with is not there" in problem.message, problem.message)
        val (written, _) = cut(block, atTen, flipped = true)
        assertEquals(written, DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single())
    }
}
