package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchDirection
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.changesNothing
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A sketch's regions turned about an axis in its plane: volumes as Pappus's theorem gives them. */
class RevolveTest {
    /** A sketch on the XY plane holding the rectangle from ([x0], [y0]) to ([x1], [y1]), and the id of its left side. */
    private fun rectangle(x0: Double, y0: Double, x1: Double, y1: Double): Pair<SketchDefinition, SketchCurveId> {
        var sketch = SketchDefinition()
        val corners = listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1).map { (x, y) ->
            sketch.addingPoint(x, y).also { sketch = it.first }.second
        }
        val sides = corners.indices.map { i ->
            sketch.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.also { sketch = it.first }.second
        }
        return sketch to sides[3]
    }

    private fun revolved(
        sketch: SketchDefinition,
        axis: RevolveAxis = RevolveAxis.OfSketch(SketchDirection.Y),
        angle: String = "360 deg",
        part: Part = Part(),
    ): Triple<Part, FeatureId, FeatureId> {
        val (sketched, drawn) = part.adding("profile", SketchFeature(sketch))
        val (turned, revolve) = sketched.adding("turned", RevolveFeature(ProfileDefinition.Sketched(drawn), axis, angle))
        return Triple(turned, drawn, revolve)
    }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volumeOf(evaluation: Evaluation, id: FeatureId) = MassProperties.of(evaluation.solids.getValue(BodyId(id.value))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aRectangleTurnedAboutTheSketchsAxisIsATubeAndAPartTurnIsItsShare() {
        val (ring, _) = rectangle(10.0, 0.0, 20.0, 30.0)
        val (whole, _, revolve) = revolved(ring)
        // Pappus: the area, 10 × 30, times the path of its centroid, at x = 15, round the turn.
        assertNear(PI * (20.0 * 20.0 - 10.0 * 10.0) * 30.0, volumeOf(evaluate(whole), revolve), "a full turn")
        val (quarter, _, part) = revolved(ring, angle = "90 deg")
        val evaluation = evaluate(quarter)
        assertNear(PI * (20.0 * 20.0 - 10.0 * 10.0) * 30.0 / 4, volumeOf(evaluation, part), "a quarter turn")
        val faces = evaluation.solids.getValue(BodyId(part.value)).faces.map { it.name }
        assertTrue(
            FaceName("${part.value}.start") in faces && FaceName("${part.value}.end") in faces,
            "a part turn ends in the profile: $faces",
        )
    }

    @Test
    fun aCircleTurnedIsATorusAndARectangleTurnedAboutItsOwnSideIsACylinder() {
        val (withCentre, centre) = SketchDefinition().addingPoint(15.0, 10.0)
        val circle = withCentre.addingCurve { SketchCurve.Circle(it, centre, 5.0) }.first
        val (torus, _, ring) = revolved(circle)
        assertNear(2 * PI * PI * 15.0 * 25.0, volumeOf(evaluate(torus), ring), "2π²·R·r²")
        val (post, side) = rectangle(0.0, 0.0, 10.0, 30.0)
        val (cylinder, _, turned) = revolved(post, RevolveAxis.Line(side))
        assertNear(PI * 10.0 * 10.0 * 30.0, volumeOf(evaluate(cylinder), turned), "about its own left side, which sweeps nothing")
    }

    @Test
    fun aRevolveCutsAsAnExtrusionDoes() {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "40 mm")).first
        val (groove, _) = rectangle(15.0, 10.0, 25.0, 20.0)
        val (cut, _, revolve) = revolved(groove, part = block)
        val cutting = cut.updating(revolve) { feature ->
            feature.copy(definition = (feature.definition as RevolveFeature).copy(operation = Operation.Cut()))
        }
        val evaluation = evaluate(cutting)
        val left = MassProperties.of(evaluation.solids.getValue(BodyId("F1"))).volume
        // The ring the groove turns, 15 to 25 mm from the y axis: the quarter of it where x and z are not negative is in the block.
        assertNear(40.0 * 40.0 * 40.0 - PI * (25.0 * 25.0 - 15.0 * 15.0) * 10.0 / 4, left, "a quarter of the groove's ring cut")
    }

    @Test
    fun anAngleOf0TurnsNothingAndIsNoProblem() {
        val (ring, _) = rectangle(10.0, 0.0, 20.0, 30.0)
        val (part, _, revolve) = revolved(ring, angle = "0 deg")
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        assertTrue(evaluation.bodies.isEmpty(), "no volume")
        assertNotNull(assertIs<FeatureOutcome.Done>(evaluation.outcomes[revolve]).turn, "its handle still has an axis to turn about")
    }

    @Test
    fun aCutRevolvedThroughNoAngleLeavesItsTargetAlone() {
        val (ring, _) = rectangle(10.0, 0.0, 20.0, 30.0)
        val (block, target) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "40 mm"))
        val (part, _, turn) = revolved(ring, angle = "0 deg", part = block)
        val cutting = part.updating(turn) { feature ->
            feature.copy(definition = (feature.definition as RevolveFeature).copy(operation = Operation.Cut()))
        }
        val result = evaluate(cutting)
        assertTrue(result.changesNothing(cutting.feature(turn)))
        assertNear(40.0 * 40.0 * 40.0, volumeOf(result, target), "the block is unchanged")
    }

    @Test
    fun anAngleBelow0OrPastATurnAndAnAxisNotInTheSketchAreProblems() {
        val (ring, _) = rectangle(10.0, 0.0, 20.0, 30.0)
        listOf("-5 deg" to "turns it no way", "400 deg" to "past a full turn", "10 mm" to "not an angle").forEach { (angle, said) ->
            val (part, _, revolve) = revolved(ring, angle = angle)
            val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(part).outcomes[revolve]).problem
            assertTrue(said in problem.message, problem.message)
        }
        val (part, _, revolve) = revolved(ring, RevolveAxis.Line(SketchCurveId("C99")))
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(part).outcomes[revolve]).problem
        assertTrue("is not a line of the sketch" in problem.message, problem.message)
        val (written, _, _) = revolved(ring, RevolveAxis.Line(SketchCurveId("C5")), "45 deg")
        assertEquals(written, DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single(), "reads back as written")
    }
}
