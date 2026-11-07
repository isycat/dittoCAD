package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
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
    private val boss = FeatureDefinition.Extrude(
        ProfileDefinition.Rectangle("10 mm", "10 mm"),
        "10 mm",
        origin = listOf("15 mm", "15 mm", "10 mm"),
        operation = ExtrudeOperation.Join(),
    )
    private val hole = FeatureDefinition.Extrude(
        ProfileDefinition.Circle("3 mm"),
        "-40 mm",
        origin = listOf("20 mm", "20 mm", "30 mm"),
        operation = ExtrudeOperation.Cut(),
    )
    private val plate = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")

    private fun volumeOf(document: Document): Double =
        MassProperties.of(Evaluator().evaluate(document).bodies.getValue(BodyId("F2"))).volume

    @Test
    fun aHoleAddedBeforeTheBossItCrossesStillCutsTheBoss() {
        val document = Document().adding("hole", hole).first.adding("plate", plate).first.adding("boss", boss).first
        val evaluation = Evaluator().evaluate(document)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf("F2", "F3", "F1"), evaluation.order.map { it.value })
        assertNear(16000.0 + 1000.0 - PI * 9.0 * 20.0, volumeOf(document))
    }

    @Test
    fun raisingTheBossPriorityAppliesItAfterTheHole() {
        val document = Document().adding(
            "hole",
            hole,
        ).first.adding("plate", plate).first.adding("boss", boss, priority = 1).first
        val evaluation = Evaluator().evaluate(document)
        assertEquals(listOf("F2", "F1", "F3"), evaluation.order.map { it.value })
        assertNear(16000.0 + 1000.0 - PI * 9.0 * 10.0, volumeOf(document))
    }

    @Test
    fun aDependencyCycleIsNamedAndBlocksOnlyItsMembers() {
        val listing = { id: String ->
            ExtrudeOperation.Join(TargetScope(TargetMode.LISTED, include = listOf(BodyId(id))))
        }
        val document = Document()
            .adding("plate", plate).first
            .adding("a", boss.copy(operation = listing("F3"))).first
            .adding("b", boss.copy(operation = listing("F2"))).first
        val evaluation = Evaluator().evaluate(document)
        assertEquals(listOf(FeatureId("F1")), evaluation.order)
        for (member in listOf("F2", "F3")) {
            val outcome = evaluation.outcomes.getValue(FeatureId(member))
            assertTrue(outcome is FeatureOutcome.Failed && "F2 and F3" in outcome.problem.message, "$member: $outcome")
        }
        assertTrue(evaluation.outcomes.getValue(FeatureId("F1")) is FeatureOutcome.Done)
    }

    private fun assertNear(expected: Double, actual: Double) {
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "expected $expected, got $actual")
    }
}
