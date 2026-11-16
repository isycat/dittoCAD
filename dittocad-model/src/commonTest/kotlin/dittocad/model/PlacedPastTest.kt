package dittocad.model

import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.PlacedPast
import dittocad.model.evaluation.inversions
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Where a priority decides between two steps that act on the same volumes against what dependencies and kinds alone
 * would decide, both are told, each with the other; steps a priority moves past others they never meet are not.
 */
class PlacedPastTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val boss =
        ExtrudeFeature(ProfileDefinition.Circle("8 mm"), "10 mm", origin = listOf("20 mm", "15 mm", "20 mm"), operation = Operation.Add())
    private val hole =
        ExtrudeFeature(ProfileDefinition.Circle("4 mm"), "40 mm", origin = listOf("20 mm", "15 mm", "-5 mm"), operation = Operation.Cut())
    private val post = ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "20 mm", origin = listOf("80 mm", "0 mm", "0 mm"))

    private val part = Part().adding("block", block).first.adding("boss", boss).first.adding("hole", hole).first.adding("post", post).first

    private fun step(id: Int) = OrderStep.Apply(FeatureId("F$id"))

    @Test
    fun noPrioritySetTellsNothing() {
        assertEquals(emptyMap<ElementId?, Map<OrderStep, PlacedPast>>(), Evaluator().evaluate(part).placed)
    }

    @Test
    fun aHolePlacedBeforeTheBossItCrossesAndTheBossAfterItAreToldEachWithTheOther() {
        val priorities = mapOf("block" to -2, "hole" to -1, "boss" to 0, "post" to 5)
        val placed = part.copy(features = part.features.map { it.copy(priority = priorities.getValue(it.name)) })
        val evaluation = Evaluator().evaluate(placed)
        assertEquals(listOf("F1", "F3", "F2", "F4"), evaluation.order.map { it.value })
        val expected = mapOf<OrderStep, PlacedPast>(
            step(3) to PlacedPast(step(2), after = false),
            step(2) to PlacedPast(step(3), after = true),
        )
        assertEquals(
            mapOf<ElementId?, Map<OrderStep, PlacedPast>>(null to expected),
            evaluation.placed,
            "the post, after both by priority, meets neither",
        )
    }

    @Test
    fun theStepsPutOtherWayRoundAreFoundAsEveryPairWouldFindThem() {
        val random = kotlin.random.Random(SEED)
        repeat(50) {
            val ranks = (0 until random.nextInt(1, 40)).map { random.nextInt(20) }
            val every = ranks.indices.flatMap { i -> (i + 1 until ranks.size).filter { j -> ranks[i] > ranks[j] }.map { i to it } }
            assertEquals(every.toSet(), inversions(ranks).toSet(), "$ranks")
            assertEquals(every.size, inversions(ranks).size)
        }
    }

    private companion object {
        const val SEED = 17
    }
}
