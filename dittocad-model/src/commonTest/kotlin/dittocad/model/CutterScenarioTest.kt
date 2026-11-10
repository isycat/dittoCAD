package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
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
import dittocad.model.evaluation.TargetReason
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One negative extrusion through two bodies: one feature, two inferred targets, an editable cutter, consistent
 * recomputation, explicit overrides that survive saving, and the cutter volume kept with the feature.
 */
class CutterScenarioTest {
    private val left = BodyId("F1")
    private val right = BodyId("F2")
    private val cut = FeatureId("F3")

    /** Two 40 x 40 x 20 blocks side by side and one cylinder r = `hole` cut down through both where they meet. */
    private fun document(): Part {
        var document = Part()
            .withParameter("gap", "10 mm")
            .withParameter("hole", "12 mm")
            .withParameter("depth", "30 mm")
        document = document.adding(
            "left block",
            FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm"),
        ).first
        document = document.adding(
            "right block",
            FeatureDefinition.Extrude(
                ProfileDefinition.Rectangle("40 mm", "40 mm"),
                "20 mm",
                origin = listOf("40 mm + gap", "0 mm", "0 mm"),
            ),
        ).first
        document = document.adding(
            "through hole",
            FeatureDefinition.Extrude(
                ProfileDefinition.Circle("hole"),
                "-depth",
                origin = listOf("40 mm + gap / 2", "20 mm", "25 mm"),
                operation = Operation.Cut(),
            ),
        ).first
        return document
    }

    private fun volume(body: Body) = MassProperties.of(body).volume

    private fun assertValid(evaluation: Evaluation) {
        assertTrue(evaluation.problems.isEmpty(), "problems: ${evaluation.problems}")
        evaluation.bodies.values.forEach {
            assertTrue(BodyCheck.findings(it).isEmpty(), "invalid body: ${BodyCheck.findings(it)}")
        }
    }

    /** Exact volume of a 40 x 40 x 20 block minus the cylinder's part on its side of the plane x = 40 + gap / 2. */
    private fun cutBlockVolume(hole: Double, gap: Double): Double {
        val half = gap / 2
        if (half >= hole) return 32000.0
        val segment = hole * hole * acos(half / hole) - half * sqrt(hole * hole - half * half)
        return 32000.0 - segment * 20.0
    }

    @Test
    fun oneCutRemovesMaterialFromBothBlocks() {
        val evaluation = Evaluator().evaluate(document())
        assertValid(evaluation)
        assertEquals(listOf(FeatureId("F1"), FeatureId("F2"), cut), evaluation.order)
        assertEquals(listOf(left, right), evaluation.targetsOf(cut)!!.targets)
        assertTrue(evaluation.targetsOf(cut)!!.decisions.all { it.reason == TargetReason.OVERLAPS })
        val expected = cutBlockVolume(12.0, 10.0)
        assertNear(expected, volume(evaluation.bodies.getValue(left)))
        assertNear(expected, volume(evaluation.bodies.getValue(right)))
        assertNear(
            PI * 144.0 * 30.0,
            volume(evaluation.tools.getValue(cut)),
            "the cutter volume stays with the feature",
        )
    }

    @Test
    fun editingTheCutterRecomputesOnlyTheCut() {
        val evaluator = Evaluator()
        evaluator.evaluate(document())
        val before = evaluator.computations
        val evaluation = evaluator.evaluate(document().withParameter("hole", "8 mm"))
        assertValid(evaluation)
        assertEquals(1, evaluator.computations - before, "only the cut reads 'hole'")
        assertNear(cutBlockVolume(8.0, 10.0), volume(evaluation.bodies.getValue(left)))
    }

    @Test
    fun aLongEditingSessionKeepsTheCacheBounded() {
        val evaluator = Evaluator()
        repeat(60) { step -> evaluator.evaluate(document().withParameter("hole", "${6.0 + step * 0.01} mm")) }
        // What the last eight evaluations made is kept, so as many undos compute nothing anew; nothing older is.
        assertTrue(
            evaluator.cachedResults <= 8 * document().features.size,
            "the cache holds ${evaluator.cachedResults} results",
        )
    }

    @Test
    fun movingABlockAwayChangesTheTargetsVisibly() {
        val evaluator = Evaluator()
        val first = evaluator.evaluate(document())
        val second = evaluator.evaluate(document().withParameter("gap", "30 mm"))
        assertValid(second)
        assertEquals(
            emptyList(),
            second.targetsOf(cut)!!.targets,
            "a 12 mm hole centred in a 30 mm gap meets neither block",
        )
        val change = second.targetChangesSince(first).single()
        assertEquals(cut, change.feature)
        assertEquals(listOf(left, right), change.lost)
        assertTrue(second.targetsOf(cut)!!.decisions.all { it.reason == TargetReason.APART })
    }

    @Test
    fun anExplicitExcludeHoldsThroughRecomputationAndSaving() {
        val excluded = document().updating(cut) { feature ->
            val extrude = feature.definition as FeatureDefinition.Extrude
            feature.copy(
                definition = extrude.copy(operation = Operation.Cut(TargetScope(exclude = listOf(right)))),
            )
        }
        val reloaded = DocumentFormat.decode(DocumentFormat.encode(Document.of(excluded))).parts.single()
        assertEquals(excluded, reloaded)
        assertEquals(DocumentFormat.encode(Document.of(excluded)), DocumentFormat.encode(Document.of(reloaded)))
        val evaluation = Evaluator().evaluate(reloaded.withParameter("hole", "14 mm"))
        assertValid(evaluation)
        assertEquals(listOf(left), evaluation.targetsOf(cut)!!.targets)
        assertEquals(TargetReason.EXCLUDED, evaluation.targetsOf(cut)!!.decisions.single { it.body == right }.reason)
        assertNear(32000.0, volume(evaluation.bodies.getValue(right)))
    }

    @Test
    fun aListedTargetThatDisappearsIsReportedNotIgnored() {
        val listed = document()
            .updating(cut) { feature ->
                val extrude = feature.definition as FeatureDefinition.Extrude
                feature.copy(
                    definition = extrude.copy(operation = Operation.Cut(TargetScope(include = listOf(right)))),
                )
            }
            .updating(FeatureId("F2")) { it.copy(suppressed = true) }
        val evaluation = Evaluator().evaluate(listed)
        val outcome = evaluation.outcomes.getValue(cut)
        assertTrue(outcome is FeatureOutcome.Failed && "F2" in outcome.problem.message, "outcome: $outcome")
        assertTrue(outcome.problem.remedy != null)
    }

    @Test
    fun aNegativeDistanceSweepsTheProfileWhereItIsDrawn() {
        val document = Part()
            .adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
            .adding(
                "pocket",
                FeatureDefinition.Extrude(
                    ProfileDefinition.Rectangle("10 mm", "20 mm"),
                    "-4 mm",
                    origin = listOf("5 mm", "5 mm", "10 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
        val evaluation = Evaluator().evaluate(document)
        val pocket = evaluation.tools.getValue(FeatureId("F2")).bounds
        assertEquals(Vec3(5.0, 5.0, 6.0), pocket.min, "the pocket starts where its corner is drawn and goes down")
        assertEquals(Vec3(15.0, 25.0, 10.0), pocket.max)
        assertNear(40.0 * 40.0 * 10.0 - 10.0 * 20.0 * 4.0, volume(evaluation.bodies.getValue(BodyId("F1"))), "the pocket's volume")
    }

    private fun assertNear(expected: Double, actual: Double, what: String = "") {
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what expected $expected, got $actual")
    }
}
