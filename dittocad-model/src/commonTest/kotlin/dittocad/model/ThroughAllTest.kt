package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Extrusions without end: a hole through everything there, from its profile in one direction or both. */
class ThroughAllTest {
    private val lower = BodyId("F1")
    private val upper = BodyId("F2")

    /** A 40 x 40 plate `thickness` thick at the origin, and another 10 mm thick 20 mm above it. */
    private val plates = Part()
        .withParameter("thickness", "10 mm")
        .adding("lower", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "thickness")).first
        .adding(
            "upper",
            ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "30 mm")),
        ).first

    /** A circle of radius 5 mm at (20, 20) at height [z], run without end in [direction] with [operation]. */
    private fun hole(z: String, direction: Direction, operation: Operation = Operation.Cut()) = ExtrudeFeature(
        ProfileDefinition.Circle("5 mm"),
        "1 mm",
        origin = listOf("20 mm", "20 mm", z),
        operation = operation,
        extent = Extent.ThroughAll(direction),
    )

    private fun evaluate(document: Part): Evaluation = Evaluator().evaluate(document).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation, body: BodyId) = MassProperties.of(evaluation.bodies.getValue(body)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun drilled(thickness: Double) = 40.0 * 40.0 * thickness - PI * 25.0 * thickness

    @Test
    fun aCutWithoutEndFromAboveGoesThroughEveryBodyBelowIt() {
        val evaluation = evaluate(plates.adding("drill", hole("50 mm", Direction.AGAINST)).first)
        assertNear(drilled(10.0), volume(evaluation, lower), "the lower plate")
        assertNear(drilled(10.0), volume(evaluation, upper), "the upper plate")
    }

    @Test
    fun aCutWithoutEndRunsOnlyTheWayItIsToldOrBothWays() {
        val upward = evaluate(plates.adding("drill", hole("20 mm", Direction.ALONG)).first)
        assertNear(40.0 * 40.0 * 10.0, volume(upward, lower), "the plate below a cut running upward is whole")
        assertNear(drilled(10.0), volume(upward, upper), "the plate above it is drilled")
        val both = evaluate(plates.adding("drill", hole("20 mm", Direction.BOTH)).first)
        assertNear(drilled(10.0), volume(both, lower), "both ways, the plate below")
        assertNear(drilled(10.0), volume(both, upper), "both ways, the plate above")
    }

    @Test
    fun aCutWithoutEndFollowsTheBodiesItRunsThroughAsTheyGrow() {
        val document = plates.adding("drill", hole("50 mm", Direction.AGAINST)).first.withParameter("thickness", "25 mm")
        val evaluation = evaluate(document)
        assertNear(drilled(25.0), volume(evaluation, lower), "the thickened plate, still drilled through")
    }

    @Test
    fun anIntersectionWithoutEndKeepsWhatLiesWithinItsProfileAllTheWayThrough() {
        val evaluation = evaluate(plates.adding("core", hole("50 mm", Direction.AGAINST, Operation.Intersect())).first)
        assertNear(PI * 25.0 * 10.0, volume(evaluation, lower), "the lower plate's core")
        assertNear(PI * 25.0 * 10.0, volume(evaluation, upper), "the upper plate's core")
    }

    @Test
    fun aBodyCannotRunWithoutEndSoNeitherANewBodyNorAJoinDoes() {
        listOf(Operation.NewBody, Operation.Add()).forEach { operation ->
            val (document, pin) = plates.adding("pin", hole("50 mm", Direction.AGAINST, operation))
            val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(document).outcomes[pin]).problem
            assertTrue("without end" in problem.message, problem.message)
        }
    }

    @Test
    fun anExtentWithoutEndIsSavedAndAFileWithoutOneRunsAsFarAsItsDistance() {
        val document = plates.adding("drill", hole("50 mm", Direction.BOTH)).first
        val text = DocumentFormat.encode(Document.of(document))
        assertTrue("\"kind\": \"through-all\"" in text, text)
        assertEquals(document, DocumentFormat.decode(text).parts.single())
        val older = (
            DocumentFormat.decode(
                DocumentFormat.encode(Document.of(plates)),
            ).parts.single().feature(FeatureId("F1")).definition as ExtrudeFeature
            )
        assertEquals(Extent.Distance, older.extent)
    }
}
