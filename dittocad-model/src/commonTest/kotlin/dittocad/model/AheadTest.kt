package dittocad.model

import dittocad.kernel.Tasks
import dittocad.model.document.Axis
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plan, evaluation gap 3: the chains of a part's steps that read nothing of each other are made side by side the first
 * time the part is evaluated, and the evaluation in order then computes none of them anew. What it makes is what an
 * evaluation on one processor makes, volume for volume and face for face in the same order, whichever chain is made
 * first.
 */
class AheadTest {
    /** The work given last made first, one piece after another: no order of the chains is the part's own. */
    private object Backwards : Tasks {
        override fun <T> all(work: List<() -> T>): List<T> = work.asReversed().map { it() }.asReversed()
    }

    /**
     * [plates] plates side by side, 30 apart along y, each a volume of its own with a hole through it and a pattern of
     * that hole, 4 holes a plate: plate k is feature 3k + 1, its hole 3k + 2 and its pattern 3k + 3.
     */
    private fun plates(plates: Int = 4): Part = (0 until plates).fold(Part()) { part, k ->
        val plate = ExtrudeFeature(
            ProfileDefinition.Rectangle("34 mm", "20 mm"),
            "10 mm",
            origin = listOf("0 mm", "${k * 30} mm", "0 mm"),
        )
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "30 mm",
            origin = listOf("5 mm", "${k * 30 + 10} mm", "-10 mm"),
            operation = Operation.Cut(),
        )
        val (holed, cut) = part.adding("plate ${k + 1}", plate).first.adding("hole ${k + 1}", hole)
        holed.adding("holes ${k + 1}", PatternFeature(cut, Placement.Along(Axis.X, "8 mm"), "4", Operation.Cut())).first
    }

    /** A slot along y, 4 wide and 40 long from [from], cut through whatever it meets. */
    private fun slot(from: Int, extent: Extent = Extent.Distance) = ExtrudeFeature(
        ProfileDefinition.Rectangle("4 mm", "40 mm"),
        "30 mm",
        origin = listOf("15 mm", "$from mm", "-10 mm"),
        operation = Operation.Cut(),
        extent = extent,
    )

    /** Every volume of [evaluation] in its order, with its faces' names in theirs and its volume to the last bit. */
    private fun made(evaluation: Evaluation): List<Triple<String, List<String>, Double>> = evaluation.bodies.map { (id, body) ->
        Triple(id.value, body.faces.map { it.name.value }, body.properties.volume)
    }

    private fun assertAsOnOneProcessor(part: Part, sideBySide: Evaluation) {
        val inOrder = Evaluator().evaluate(part)
        assertEquals(emptyList(), inOrder.problems)
        assertEquals(made(inOrder), made(sideBySide), "the same volumes, faces and order")
        assertEquals(inOrder.order, sideBySide.order)
        assertEquals(inOrder.outcomes, sideBySide.outcomes)
    }

    @Test
    fun chainsApartAreMadeAheadAndTheEvaluationInOrderComputesNoneAnew() {
        val part = plates()
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertTrue(evaluator.computedAhead >= part.features.size, "each step made ahead: ${evaluator.computedAhead}")
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun aCutThroughTwoChainsIsMadeWithBothOfThem() {
        // The slot runs from the middle of the first plate into the second: three chains become two.
        val part = plates().adding("slot", slot(10)).first
        val evaluator = Evaluator(tasks = Backwards)
        val evaluation = evaluator.evaluate(part)
        assertEquals(0, evaluator.computations - evaluator.computedAhead, "steps the evaluation in order computed anew")
        assertAsOnOneProcessor(part, evaluation)
    }

    @Test
    fun aPartEvaluatedBeforeIsNotMadeAheadAgain() {
        val part = plates()
        val evaluator = Evaluator(tasks = Backwards)
        evaluator.evaluate(part)
        val (ahead, all) = evaluator.computedAhead to evaluator.computations
        val edited = part.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "11 mm")) }
        assertAsOnOneProcessor(edited, evaluator.evaluate(edited))
        assertEquals(ahead, evaluator.computedAhead, "nothing made ahead for an edit")
        assertEquals(3, evaluator.computations - all, "the plate edited, its hole and its pattern")
    }

    @Test
    fun aPartWithACutThroughEverythingIsEvaluatedInOrderAlone() {
        val part = plates().adding("slot", slot(10, Extent.ThroughAll(Direction.BOTH))).first
        val evaluator = Evaluator(tasks = Backwards)
        assertAsOnOneProcessor(part, evaluator.evaluate(part))
        assertEquals(0, evaluator.computedAhead)
    }
}
