package dittocad.model

import dittocad.code.Checked
import dittocad.code.CodeToken
import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.code.Declarations
import dittocad.code.FaceValue
import dittocad.code.Frontend
import dittocad.code.Script
import dittocad.code.Span
import dittocad.code.Suggestions
import dittocad.code.units.Quantity
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Whatever a feature's computation throws is that feature's problem, said of it by name: the model before it is still
 * made, and so is what comes after that does not need it. An exception nothing foresaw never leaves the evaluator, and
 * is said to be a fault of dittoCAD's own, what it said kept for a bug report rather than shown as the reason.
 */
class ThrownTest {
    /** A script language whose every run throws [thrown], as a fault in a feature's computation would. */
    private class Throwing(private val thrown: () -> Exception) : Frontend {
        override fun run(source: String, parameters: Map<String, Quantity>, faces: Map<String, FaceValue>): Checked<Script> = throw thrown()

        override fun readNames(source: String): Set<String> = emptySet()

        override fun withControl(source: String, id: ControlId, value: ControlValue): Checked<String> = Checked.Accepted(source)

        override fun write(declarations: Declarations): String = ""

        override fun tokens(source: String, parameters: Set<String>): List<CodeToken> = emptyList()

        override fun suggestions(source: String, caret: Int, parameters: Map<String, Quantity>) =
            Suggestions(Span(caret, caret), emptyList())
    }

    private fun block(at: String) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm", origin = listOf(at, "0 mm", "0 mm"))

    private fun assertItsOwnProblem(thrown: () -> Exception, says: String) {
        val (plated, plate) = Part().adding("plate", block("0 mm"))
        val (coded, code) = plated.adding("faulty", CodeFeature("anything", Operation.Cut()))
        val (part, after) = coded.adding("after", block("40 mm"))
        val evaluator = Evaluator(scripts = Throwing(thrown))
        val evaluation = evaluator.evaluate(part)
        val problem = evaluation.problems.single()
        assertEquals(code, problem.feature, "the problem is the throwing feature's")
        assertTrue("fault of its own" in problem.message, "it says the fault is dittoCAD's own: ${problem.message}")
        assertTrue(says !in problem.message && says in problem.fault.orEmpty(), "what was thrown kept for a report: ${problem.fault}")
        assertTrue(evaluation.outcomes[code] is FeatureOutcome.Failed, "the feature failed")
        assertEquals(setOf(BodyId.of(plate), BodyId.of(after)), evaluation.bodies.keys, "the rest is made")
        assertEquals(2000.0, evaluation.bodies.getValue(BodyId.of(plate)).properties.volume, 1e-9, "the plate before it is whole")
        // And again, from what is kept: the same, with nothing thrown out of the evaluator.
        assertEquals(listOf(problem), evaluator.evaluate(part).problems)
    }

    @Test
    fun aFeatureThatThrowsHasAProblemAndTheModelAroundItIsStillMade() {
        assertItsOwnProblem({ IllegalStateException("a face has no loops") }, "a face has no loops")
        assertItsOwnProblem({ IndexOutOfBoundsException("index 3 of 2") }, "index 3 of 2")
        assertItsOwnProblem({ NoSuchElementException() }, "NoSuchElementException")
    }
}
