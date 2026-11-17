package dittocad.ui

import dittocad.model.document.Axis
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Plan, evaluation gap 3, on the threads the app evaluates with: a part's chains of steps made side by side on the
 * JVM's processors come to what one processor makes of them, every time, and the evaluation in order computes none of
 * them anew.
 */
class ChainsSideBySideTest {
    /** [plates] plates side by side, each a volume of its own with a hole through it and a pattern of that hole. */
    private fun plates(plates: Int): Part = (0 until plates).fold(Part()) { part, k ->
        val plate = ExtrudeFeature(
            ProfileDefinition.Rectangle("50 mm", "20 mm"),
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
        holed.adding("holes ${k + 1}", PatternFeature(cut, Placement.Along(Axis.X, "8 mm"), "6", Operation.Cut())).first
    }

    private fun made(evaluation: Evaluation): List<Triple<String, List<String>, Double>> = evaluation.bodies.map { (id, body) ->
        Triple(id.value, body.faces.map { it.name.value }, body.properties.volume)
    }

    @Test
    fun chainsMadeOnEveryProcessorComeToWhatOneMakes() {
        val part = plates(PLATES)
        val inOrder = Evaluator().evaluate(part)
        assertEquals(emptyList(), inOrder.problems)
        repeat(RUNS) { run ->
            val evaluator = Evaluator(tasks = SideBySide)
            val sideBySide = evaluator.evaluate(part)
            assertEquals(made(inOrder), made(sideBySide), "run $run: the same volumes, faces and order")
            assertEquals(inOrder.outcomes, sideBySide.outcomes, "run $run")
            assertEquals(0, evaluator.computations - evaluator.computedAhead, "run $run: steps the evaluation in order computed anew")
        }
    }

    private companion object {
        const val PLATES = 12
        const val RUNS = 5
    }
}
