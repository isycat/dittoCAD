package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SketchProblemTest {
    private val disc = SketchDefinition().addingPoint(0.0, 0.0).let { (with, centre) ->
        with.addingCurve { SketchCurve.Circle(it, centre, 1.0) }.first
    }

    private fun SketchDefinition.withFlatLoop(): SketchDefinition {
        val (left, a) = addingPoint(2.0, 5.0)
        val (right, b) = left.addingPoint(8.0, 5.0)
        return right.addingCurve { SketchCurve.Line(it, a, b) }.first.addingCurve {
            SketchCurve.Spline(it, b, a, 1, listOf(0.0, 0.0, 1.0, 1.0), listOf(listOf(8.0, 5.0), listOf(2.0, 5.0)))
        }.first
    }

    @Test
    fun aLoopAroundNothingIsMarkedWhereItLiesAndTheDiscStillExtrudes() {
        val (drawn, sketch) = Part().adding("drawing", SketchFeature(disc.withFlatLoop()))
        val (made, pin) = drawn.adding("pin", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "3 mm"))
        val session = Session(drawn, "pin")
        session.change(made)
        val evaluation = session.evaluation
        assertTrue(evaluation.problems.isEmpty())
        assertTrue(session.resultOf(session.active).holds)
        val problems = evaluation.regionProblems
        assertEquals(setOf("a loop encloses no area"), problems.map { it.message }.toSet())
        assertEquals(setOf("spread its corners apart"), problems.map { it.remedy }.toSet())
        assertEquals(setOf(sketch), problems.map { it.feature }.toSet())
        assertIs<FeatureOutcome.Done>(evaluation.outcomes.getValue(sketch))
        val marks = session.failing.flatMap { it.at }.toSet()
        assertEquals(setOf(Vec3(2.0, 5.0, 0.0), Vec3(8.0, 5.0, 0.0)), marks)
        val solid = evaluation.bodies.getValue(BodyId(pin.value)).solid
        assertEquals(3.0 * PI, MassProperties.of(solid).volume, 1e-9)
        session.undo()
        assertTrue(session.evaluation.bodies.isEmpty())
        assertEquals(marks, session.failing.flatMap { it.at }.toSet())
    }

    @Test
    fun aSweepWithNoRegionFailsWithoutReportingTheSamePlaceTwice() {
        val (drawn, sketch) = Part().adding("drawing", SketchFeature(SketchDefinition().withFlatLoop()))
        val (made, pin) = drawn.adding("pin", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "3 mm"))
        val session = Session(made, "pin")
        val evaluation = session.evaluation
        assertIs<FeatureOutcome.Failed>(evaluation.outcomes.getValue(pin))
        assertEquals(pin, evaluation.problems.single().feature)
        val places = session.failing.flatMap { it.at }
        assertEquals(2, places.size)
        assertEquals(setOf(Vec3(2.0, 5.0, 0.0), Vec3(8.0, 5.0, 0.0)), places.toSet())
    }

    @Test
    fun movingThePlaneMovesTheMarksAndRemovingTheLoopClearsThemInThePreview() {
        val drawing = disc.withFlatLoop()
        val (part, id) = Part().adding("drawing", SketchFeature(drawing))
        val evaluator = Evaluator()
        val before = evaluator.evaluate(part)
        val moved = drawing.copy(origin = listOf("0 mm", "0 mm", "7 mm"))
        val after = evaluator.evaluate(part.updating(id) { it.copy(definition = SketchFeature(moved)) })
        val marks = before.withSketchesOf(after).regionProblems.flatMap { it.at }
        assertEquals(setOf(Vec3(2.0, 5.0, 7.0), Vec3(8.0, 5.0, 7.0)), marks.toSet())
        val repaired = evaluator.evaluate(part.updating(id) { it.copy(definition = SketchFeature(disc)) })
        assertTrue(after.withSketchesOf(repaired).regionProblems.isEmpty())
    }

    @Test
    fun showingNewProblemsFindsOnlyTheChangedSketchAgain() {
        for (others in listOf(10, 1_000)) {
            val (part, id) = Part().adding("drawing", SketchFeature(disc))
            val many = (1..others).fold(part) { placed, n -> placed.adding("disc $n", SketchFeature(disc)).first }
            val evaluator = Evaluator()
            assertTrue(evaluator.evaluate(many).regionProblems.isEmpty())
            val before = evaluator.sketchesDrawn
            val result = evaluator.evaluate(many.updating(id) { it.copy(definition = SketchFeature(disc.withFlatLoop())) })
            assertEquals(setOf(id), result.regionProblems.map { it.feature }.toSet())
            assertEquals(1, evaluator.sketchesDrawn - before)
        }
    }
}
