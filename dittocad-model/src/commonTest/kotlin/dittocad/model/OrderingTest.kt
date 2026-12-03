package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Evaluation order comes from dependencies, effects and priority, never from when a feature was added. */
class OrderingTest {
    private val boss = ExtrudeFeature(
        ProfileDefinition.Rectangle("10 mm", "10 mm"),
        "10 mm",
        origin = listOf("15 mm", "15 mm", "10 mm"),
        operation = Operation.Add(),
    )
    private val hole = ExtrudeFeature(
        ProfileDefinition.Circle("3 mm"),
        "-40 mm",
        origin = listOf("20 mm", "20 mm", "30 mm"),
        operation = Operation.Cut(),
    )
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")

    private fun volumeOf(document: Part): Double = MassProperties.of(Evaluator().evaluate(document).solids.getValue(BodyId("F2"))).volume

    @Test
    fun aHoleAddedBeforeTheBossItCrossesStillCutsTheBoss() {
        val document = Part().adding("hole", hole).first.adding("plate", plate).first.adding("boss", boss).first
        val evaluation = Evaluator().evaluate(document)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf("F2", "F3", "F1"), evaluation.order.map { it.value })
        assertNear(16000.0 + 1000.0 - PI * 9.0 * 20.0, volumeOf(document))
    }

    @Test
    fun raisingTheBossPriorityAppliesItAfterTheHole() {
        val document = Part().adding(
            "hole",
            hole,
        ).first.adding("plate", plate).first.adding("boss", boss, priority = 1).first
        val evaluation = Evaluator().evaluate(document)
        assertEquals(listOf("F2", "F1", "F3"), evaluation.order.map { it.value })
        assertNear(16000.0 + 1000.0 - PI * 9.0 * 10.0, volumeOf(document))
    }

    @Test
    fun anElementsPriorityPlacesItAmongTheFeaturesBesideItAsAFeaturesDoes() {
        val (withElement, element) = Part().adding("plate", plate).first.addingElement("bosses")
        val document = withElement.adding("boss", boss, element = element).first.adding("hole", hole).first
        assertEquals(listOf("F2", "F1", "F3"), Evaluator().evaluate(document).order.map { it.value }, "taken in first, as ever")
        val later = document.copy(elements = document.elements.map { it.copy(priority = 1) })
        assertEquals(listOf("F1", "F3", "F2"), Evaluator().evaluate(later).order.map { it.value }, "after the hole, which then misses it")
    }

    @Test
    fun aDependencyCycleIsNamedAndBlocksOnlyItsMembers() {
        val listing = { id: String ->
            Operation.Add(TargetScope(TargetMode.LISTED, include = listOf(BodyId(id))))
        }
        val document = Part()
            .adding("plate", plate).first
            .adding("a", boss.copy(operation = listing("F3"))).first
            .adding("b", boss.copy(operation = listing("F2"))).first
        val evaluation = Evaluator().evaluate(document)
        assertEquals(listOf(FeatureId("F1")), evaluation.order)
        for ((member, other) in listOf("F2" to "b", "F3" to "a")) {
            val outcome = evaluation.outcomes.getValue(FeatureId(member))
            val loop = "depends on itself: it acts on \"$other\", which acts on it"
            assertTrue(outcome is FeatureOutcome.Failed && outcome.problem.message == loop, "$member: $outcome")
            val self = if (other == "a") "b" else "a"
            val fix = "take \"$other\" out of the volumes \"$self\" acts on, or take \"$self\" out of the volumes \"$other\" acts on"
            assertEquals(fix, outcome.problem.remedy)
        }
        assertTrue(evaluation.outcomes.getValue(FeatureId("F1")) is FeatureOutcome.Done)
    }

    private fun assertNear(expected: Double, actual: Double) {
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "expected $expected, got $actual")
    }
}
