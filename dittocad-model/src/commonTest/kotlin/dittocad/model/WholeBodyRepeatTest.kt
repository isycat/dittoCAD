package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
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

/** A pattern or a mirror of a whole body: the body as every other feature leaves it, wherever the repeat is listed. */
class WholeBodyRepeatTest {
    /** A 30 x 20 x 5 plate from x = 10. */
    private val plate = ExtrudeFeature(
        ProfileDefinition.Rectangle("30 mm", "20 mm"),
        "5 mm",
        origin = listOf("10 mm", "0 mm", "0 mm"),
    )

    /** A hole of radius 3 mm through the plate at (25, 10). */
    private val hole = ExtrudeFeature(
        ProfileDefinition.Circle("3 mm"),
        "5 mm",
        origin = listOf("25 mm", "10 mm", "0 mm"),
        operation = Operation.Cut(),
    )

    private val drilled = 30.0 * 20.0 * 5.0 - PI * 9.0 * 5.0

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation, body: String) = MassProperties.of(evaluation.bodies.getValue(BodyId(body))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aMirrorListedBeforeTheHoleStillReflectsThePlateWithIt() {
        val part = Part().adding("plate", plate).first
            .adding("image", MirrorFeature(FeatureId("F1"), PlaneReference.Principal(), body = BodyId("F1"))).first
            .adding("hole", hole).first
        val evaluation = evaluate(part)
        assertNear(drilled, volume(evaluation, "F1"), "the plate drilled")
        assertNear(drilled, volume(evaluation, "F2"), "its image drilled too, though the mirror is listed first")
        assertNear(-40.0, evaluation.bodies.getValue(BodyId("F2")).bounds.min.x, "reflected in the YZ plane")
        val order = evaluation.order
        assertTrue(order.indexOf(FeatureId("F2")) > order.indexOf(FeatureId("F3")), "the copy comes after the cut: $order")
    }

    @Test
    fun aPatternOfTheWholeBodyRepeatsItsHoleAndAFeaturesVolumeDoesNot() {
        val whole = Part().adding("plate", plate).first.adding("hole", hole).first
            .adding("row", PatternFeature(FeatureId("F1"), Placement.Along(Axis.Y, "30 mm"), "3", body = BodyId("F1"))).first
        val evaluation = evaluate(whole)
        assertNear(drilled, volume(evaluation, "F3/2"), "the second plate drilled")
        assertNear(drilled, volume(evaluation, "F3/3"), "the third plate drilled")
        val made = evaluate(
            Part().adding("plate", plate).first.adding("hole", hole).first
                .adding("row", PatternFeature(FeatureId("F1"), Placement.Along(Axis.Y, "30 mm"), "3")).first,
        )
        assertNear(30.0 * 20.0 * 5.0, volume(made, "F3/2"), "what the plate's feature made has no hole")
    }

    @Test
    fun aBodyThatIsNotThereIsAProblemAndAWholeBodyRepeatReadsBackAsWritten() {
        val (part, mirror) = Part().adding("plate", plate).first
            .adding("image", MirrorFeature(FeatureId("F1"), PlaneReference.Principal(), body = BodyId("F1/gone")))
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(part).outcomes[mirror]).problem
        assertTrue("the volume it repeats, \"gone\", is not there" in problem.message, problem.message)
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single())
    }
}
