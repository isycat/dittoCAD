package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An element made after a part is evaluated costs what it touches, however many others the part has, as a file with a
 * Fillet for each of its many fillets: no other step is gone through, and the order is not worked out again. What it
 * makes is what an evaluation from nothing makes. Counted, never timed.
 */
class AddedStepTest {
    private fun block(at: Int) = ExtrudeFeature(
        ProfileDefinition.Rectangle("20 mm", "20 mm"),
        "10 mm",
        origin = listOf("${(at % ACROSS) * 30} mm", "${(at / ACROSS) * 30} mm", "0 mm"),
    )

    /** Block [id]'s edge [side] at its top, of [size]. */
    private fun edge(id: Int, side: Int, size: String, shape: BlendShape = BlendShape.CHAMFER) =
        BlendFeature(listOf(EdgeReference(FaceReference("F$id.top"), FaceReference("F$id.side$side"))), size, shape)

    /** [count] blocks apart from each other, features 1 to [count], and a Fillet of an edge of each after them. */
    private fun filleted(count: Int): Part {
        val blocks = (0 until count).fold(Part()) { part, at -> part.adding("block", block(at)).first }
        return (1..count).fold(blocks) { part, id -> part.adding("fillet", edge(id, 0, "2 mm", BlendShape.FILLET)).first }
    }

    private fun Part.sized(id: FeatureId, size: String): Part =
        updating(id) { it.copy(definition = (it.definition as BlendFeature).copy(size = size)) }

    private fun assertSame(fresh: Evaluation, kept: Evaluation, what: String) {
        assertEquals(fresh.order, kept.order, "the order after $what")
        assertEquals(fresh.orders[null]?.steps, kept.orders[null]?.steps, "the part's order after $what")
        assertEquals(
            fresh.orders[null]?.let { order -> order.steps.associateWith { order.needs[it] } },
            kept.orders[null]?.let { order -> order.steps.associateWith { order.needs[it] } },
            "what each step needs after $what",
        )
        assertEquals(outcomesOf(fresh), outcomesOf(kept), "the outcomes after $what")
        assertEquals(fresh.reads, kept.reads, "what each reads after $what")
        assertEquals(fresh.problems.map { "$it" }.sorted(), kept.problems.map { "$it" }.sorted(), "the problems after $what")
        assertEquals(fresh.faceMakers, kept.faceMakers, "the faces each is made after after $what")
        assertEquals(volumesOf(fresh), volumesOf(kept), "the volumes after $what")
    }

    // What a fillet runs on into is asked of it when it is needed, by an object of its own.
    private fun outcomesOf(evaluation: Evaluation) =
        evaluation.outcomes.mapValues { (_, outcome) -> if (outcome is FeatureOutcome.Done) outcome.copy(runs = null) else outcome }

    private fun volumesOf(evaluation: Evaluation) =
        evaluation.solids.mapValues { (_, solid) -> solid.properties.volume to solid.faces.map { it.name }.toSet() }

    @Test
    fun anElementMadeGoesThroughNoOther() {
        val gone = listOf(FEW, MANY).map { count ->
            val evaluator = Evaluator()
            val start = filleted(count)
            evaluator.evaluate(start)
            val (one, first) = start.adding("chamfer", edge(1, 2, "1 mm"))
            val two = one.adding("chamfer", edge(count, 2, "1 mm")).first
            val edits: List<Pair<String, Part>> = listOf(
                "a chamfer made" to one,
                "its size" to one.sized(first, "1.5 mm"),
                "it taken away" to start,
                "another made in its place" to start.adding("chamfer", edge(2, 2, "1 mm")).first,
                "two made" to two,
                "the size of a fillet before them" to two.sized(FeatureId("F${count + 1}"), "1 mm"),
            )
            edits.map { (what, part) ->
                val (steps, orders) = evaluator.stepsTaken to evaluator.ordersWorked
                val kept = evaluator.evaluate(part)
                val counted = Triple(what, evaluator.stepsTaken - steps, evaluator.ordersWorked - orders)
                assertSame(Evaluator().evaluate(part), kept, what)
                counted
            }
        }
        assertEquals(gone.first(), gone.last(), "among $FEW fillets as among $MANY")
        assertEquals(listOf(1, 1, 0, 1, 2), gone.last().take(5).map { it.second }, "steps gone through: ${gone.last()}")
        assertEquals(List(6) { 0 }, gone.last().map { it.third }, "orders worked out: ${gone.last()}")
    }

    /** One that starts from what another keeps, as a try of a size does, goes through no other step either. */
    @Test
    fun anElementMadeInALentEvaluatorGoesThroughNoOther() {
        val start = filleted(MANY)
        val evaluator = Evaluator().also { it.evaluate(start) }.lending()
        evaluator.evaluate(start)
        val steps = evaluator.stepsTaken
        val part = start.adding("chamfer", edge(1, 2, "1 mm")).first
        val kept = evaluator.evaluate(part)
        assertEquals(1, evaluator.stepsTaken - steps)
        assertSame(Evaluator().evaluate(part), kept, "a chamfer made")
    }

    /** Elements made, sized, set aside and taken away in any run, some that go before others and some that meet a fillet. */
    @Test
    fun anyRunOfElementsMadeAndEditedMakesWhatAFreshEvaluationMakes() {
        val random = Random(SEED)
        val evaluator = Evaluator()
        (1..EDITS).fold(filleted(FEW)) { before, at ->
            val block = 1 + random.nextInt(FEW)
            val blends = before.features.filter { it.definition is BlendFeature }
            val made = { definition: FeatureDefinition -> before.adding("made $at", definition).first }
            val (what, part) = when (random.nextInt(KINDS)) {
                0, 1 -> "a chamfer" to made(edge(block, 2, "1 mm"))
                2 -> "a fillet beside another" to made(edge(block, 1, "1 mm", BlendShape.FILLET))
                3 -> "a block" to made(block(FEW + at))
                4 -> "a cut" to made(block(block - 1).copy(ProfileDefinition.Circle("3 mm"), operation = Operation.Cut()))
                5, 6 -> "a size" to before.sized(blends.random(random).id, "${1 + random.nextInt(3) * 0.5} mm")
                7 -> "one set aside" to before.updating(blends.random(random).id) { it.copy(suppressed = !it.suppressed) }
                else -> "the last taken away" to before.withoutLast()
            }
            assertSame(Evaluator().evaluate(part), evaluator.evaluate(part), "$at: $what")
            part
        }
    }

    private fun Part.withoutLast(): Part = if (features.size > 2 * FEW) copy(features = features.dropLast<Feature>(1)) else this

    private companion object {
        const val FEW = 5
        const val MANY = 60
        const val ACROSS = 10
        const val SEED = 1223
        const val EDITS = 80
        const val KINDS = 10
    }
}
