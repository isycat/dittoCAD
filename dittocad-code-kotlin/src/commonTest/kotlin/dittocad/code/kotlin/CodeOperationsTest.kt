package dittocad.code.kotlin

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Conversion
import dittocad.model.document.Conversions
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A code feature that cuts, joins or intersects with the bodies its script declares, as an extrusion does with its volume. */
class CodeOperationsTest {
    private val scripts = KotlinScripts()
    private val plate = BodyId("F1")

    /** Two cylinders of radius 5 mm through the 40 x 40 x 20 plate, one at (10, 10), one at (30, 30). */
    private val pins = "val r by param(5.mm)\n" +
        "volume(\"a\", cylinder(r, 30.mm).move(10.mm, 10.mm, -5.mm))\n" +
        "volume(\"b\", cylinder(r, 30.mm).move(30.mm, 30.mm, -5.mm))\n"

    private fun document(operation: Operation): Part = Part()
        .adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
        .adding("pins", FeatureDefinition.Code(pins, operation)).first

    private fun evaluate(document: Part): Evaluation = Evaluator(scripts = scripts).evaluate(document).also {
        assertEquals(emptyList(), it.problems)
    }

    private fun volume(evaluation: Evaluation, body: BodyId) = MassProperties.of(evaluation.bodies.getValue(body)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private val plateVolume = 40.0 * 40.0 * 20.0
    private val pinsInPlate = 2 * PI * 25.0 * 20.0

    @Test
    fun aScriptRevolvesAsTheWindowDoesByPappus() {
        val source = "volume(\"ring\", revolve(rectangle(10.mm, 30.mm).at(10.mm, 0.mm), 360.deg))\n" +
            "volume(\"torus\", revolve(circle(5.mm).at(15.mm, 10.mm), 180.deg).move(100.mm, 0.mm, 0.mm))"
        val evaluation = evaluate(Part().adding("turned", FeatureDefinition.Code(source)).first)
        assertNear(
            PI * (20.0 * 20.0 - 10.0 * 10.0) * 30.0,
            volume(evaluation, BodyId("F1/ring")),
            "the ring: area times the centroid's path",
        )
        assertNear(PI * PI * 15.0 * 25.0, volume(evaluation, BodyId("F1/torus")), "half a torus, π²·R·r²")
    }

    @Test
    fun aScriptThatMakesANewBodyStillMakesItsOwnBodies() {
        val evaluation = evaluate(document(Operation.NewBody))
        assertEquals(setOf(plate, BodyId("F2/a"), BodyId("F2/b")), evaluation.bodies.keys)
        assertNear(plateVolume, volume(evaluation, plate), "the plate untouched")
    }

    @Test
    fun aScriptThatCutsRemovesAllItsBodiesFromItsTargetsAndMakesNone() {
        val evaluation = evaluate(document(Operation.Cut()))
        assertEquals(setOf(plate), evaluation.bodies.keys)
        assertNear(plateVolume - pinsInPlate, volume(evaluation, plate), "the plate less both pins")
        assertEquals(listOf(plate), assertIs<FeatureOutcome.Done>(evaluation.outcomes[FeatureId("F2")]).modified)
        assertTrue(FeatureId("F2") in evaluation.tools, "the script's volume stays part of the feature")
        assertEquals(setOf("r"), evaluation.parameters.declaredByCode.getValue(FeatureId("F2")).keys, "its parameters are still declared")
    }

    @Test
    fun aScriptThatJoinsOrIntersectsActsWithAllItsBodiesAsOneVolume() {
        val joined = evaluate(document(Operation.Join()))
        assertEquals(setOf(plate), joined.bodies.keys)
        assertNear(plateVolume + 2 * PI * 25.0 * 10.0, volume(joined, plate), "the plate with both pins standing out 5 mm each way")
        val intersected = evaluate(document(Operation.Intersect()))
        assertNear(pinsInPlate, volume(intersected, plate), "the plate keeps only the pins within it")
    }

    @Test
    fun aScriptThatCutsAndDeclaresNoBodySaysSo() {
        val document = document(Operation.Cut()).updating(FeatureId("F2")) {
            it.copy(definition = FeatureDefinition.Code("val r by param(5.mm)\n", Operation.Cut()))
        }
        val evaluation = Evaluator(scripts = scripts).evaluate(document)
        val problem = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[FeatureId("F2")]).problem
        assertTrue("declares no volume" in problem.message, problem.message)
    }

    @Test
    fun aTargetKeptInIsSavedAndConvertedWithTheScriptsOperation() {
        val listed = Operation.Cut(TargetScope(include = listOf(plate)))
        val document = document(listed)
        assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(Document.of(document))).parts.single())
        val cutting = FeatureDefinition.Extrude(
            ProfileDefinition.Circle("5 mm"),
            "30 mm",
            origin = listOf("10 mm", "10 mm", "-5 mm"),
            operation = listed,
        )
        val drill = Part().adding("drill", cutting).first.feature(FeatureId("F1"))
        val code = assertIs<Conversion.Converted>(Conversions(scripts).toCode(drill, emptyMap())).definition
        assertEquals(listed, assertIs<FeatureDefinition.Code>(code).operation)
        val back = assertIs<Conversion.Converted>(Conversions(scripts).toVisual(code, emptyMap())).definition
        assertEquals(listed, back.operation)
    }
}
