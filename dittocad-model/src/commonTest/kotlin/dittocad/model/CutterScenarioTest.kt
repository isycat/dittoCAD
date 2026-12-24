package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.TargetChange
import dittocad.model.evaluation.TargetReason
import dittocad.model.evaluation.TargetsBefore
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
            ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm"),
        ).first
        document = document.adding(
            "right block",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("40 mm", "40 mm"),
                "20 mm",
                origin = listOf("40 mm + gap", "0 mm", "0 mm"),
            ),
        ).first
        document = document.adding(
            "through hole",
            ExtrudeFeature(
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
        evaluation.solids.values.forEach {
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
    fun whetherACutTakesFromABodyIsToldByWhatItTookAlone() {
        val evaluation = Evaluator().evaluate(document())
        assertValidTargets(evaluation)
        val measured = evaluation.solids.values.flatMap(Body::faces).filter { it.measured }
        assertEquals(emptyList(), measured.map { it.name }, "no face the cut leaves is measured")
        val taken = evaluation.targetsOf(cut)!!.decisions.associate { it.body to checkNotNull(it.overlapVolume) }
        for ((body, solid) in evaluation.solids) {
            val left = 40.0 * 40.0 * 20.0 - volume(solid)
            assertEquals(left, taken.getValue(body), left * 1e-9, "$body")
        }
    }

    private fun assertValidTargets(evaluation: Evaluation) {
        assertTrue(evaluation.problems.isEmpty(), "problems: ${evaluation.problems}")
        assertEquals(setOf(left, right), evaluation.targetsOf(cut)!!.targets.toSet())
    }

    @Test
    fun oneCutRemovesMaterialFromBothBlocks() {
        val evaluation = Evaluator().evaluate(document())
        assertValid(evaluation)
        assertEquals(listOf(FeatureId("F1"), FeatureId("F2"), cut), evaluation.order)
        assertEquals(listOf(left, right), evaluation.targetsOf(cut)!!.targets)
        assertTrue(evaluation.targetsOf(cut)!!.decisions.all { it.reason == TargetReason.OVERLAPS })
        val expected = cutBlockVolume(12.0, 10.0)
        assertNear(expected, volume(evaluation.solids.getValue(left)))
        assertNear(expected, volume(evaluation.solids.getValue(right)))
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
        assertNear(cutBlockVolume(8.0, 10.0), volume(evaluation.solids.getValue(left)))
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
        assertEquals(emptyList(), second.targetsOf(cut)!!.decisions, "what it lies clear of is not recorded")
    }

    /**
     * A block moved to where another stood is defined as that one once was: the cache gives it volumes of its own, as a
     * fresh evaluation does, never the other's result named after the other (found 2026-11-13: the far block vanished,
     * and the cut cut the block moved away).
     */
    @Test
    fun aFeatureDefinedAsAnotherOnceWasMakesItsOwnVolumes() {
        val block = ProfileDefinition.Rectangle("40 mm", "40 mm")
        val cutter = ProfileDefinition.Rectangle("20 mm", "20 mm")
        fun part(right: String, far: String) = Part().adding("left", ExtrudeFeature(block, "20 mm")).first
            .adding("right", ExtrudeFeature(block, "20 mm", origin = listOf(right, "0 mm", "0 mm"))).first
            .adding("far", ExtrudeFeature(block, "20 mm", origin = listOf(far, "0 mm", "0 mm"))).first
            .adding("cut", ExtrudeFeature(cutter, "20 mm", origin = listOf("35 mm", "0 mm", "0 mm"), operation = Operation.Cut())).first
        val kept = Evaluator()
        for ((right, far) in listOf("50 mm" to "200 mm", "120 mm" to "200 mm", "120 mm" to "50 mm")) {
            val warm = kept.evaluate(part(right, far))
            val cold = Evaluator().evaluate(part(right, far))
            assertEquals(cold.bodies.keys, warm.bodies.keys, "right at $right, far at $far")
            assertEquals(cold.targetsOf(FeatureId("F4"))?.targets, warm.targetsOf(FeatureId("F4"))?.targets, "right at $right, far at $far")
            cold.solids.forEach { (id, body) -> assertNear(volume(body), volume(warm.solids.getValue(id))) }
        }
        assertEquals(listOf(BodyId("F1"), BodyId("F3")), kept.evaluate(part("120 mm", "50 mm")).targetsOf(FeatureId("F4"))?.targets)
    }

    @Test
    fun aCutsRowSaysWhenAnEditElsewhereChangesWhatItCuts() {
        val evaluator = Evaluator()
        val start = document()
        val first = evaluator.evaluate(start)
        // The blocks moved apart, a step at a time as a drag moves them: the cut, never edited, meets neither now.
        val apart = start.withParameter("gap", "20 mm")
        val further = start.withParameter("gap", "30 mm")
        val stepped = evaluator.evaluate(apart).let { second ->
            TargetsBefore().after(start, first, apart, second).after(apart, second, further, evaluator.evaluate(further))
        }
        val far = evaluator.evaluate(further)
        val change = stepped.changeOf(cut, far)
        assertEquals(TargetChange(cut, gained = emptyList(), lost = listOf(left, right)), change, "held against before the first step")
        assertEquals(null, stepped.changeOf(FeatureId("F1"), far), "the blocks' own rows say nothing")

        // Moved back, it cuts both again: its row says nothing changed.
        val back = start.withParameter("gap", "10 mm")
        assertTrue(stepped.after(further, far, back, evaluator.evaluate(back)).isEmpty(), "back as it was")

        // The cut edited itself: what it cuts is what the user asked for, and its row says nothing of before.
        val deeper = further.updating(cut) { feature ->
            feature.copy(definition = (feature.definition as ExtrudeFeature).copy(origin = listOf("45 mm", "20 mm", "0 mm")))
        }
        val moved = evaluator.evaluate(deeper)
        assertTrue(stepped.after(further, far, deeper, moved).isEmpty(), "an edit of the cut itself")

        // An edit that changes no volume a cut acts on, a rename, changes nothing.
        val renamed = further.updating(FeatureId("F1")) { it.copy(name = "base") }
        assertEquals(stepped, stepped.after(further, far, renamed, evaluator.evaluate(renamed)))
    }

    @Test
    fun anExplicitExcludeHoldsThroughRecomputationAndSaving() {
        val excluded = document().updating(cut) { feature ->
            val extrude = feature.definition as ExtrudeFeature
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
        assertNear(32000.0, volume(evaluation.solids.getValue(right)))
    }

    @Test
    fun aListedTargetThatDisappearsIsReportedNotIgnored() {
        val listed = document()
            .updating(cut) { feature ->
                val extrude = feature.definition as ExtrudeFeature
                feature.copy(
                    definition = extrude.copy(operation = Operation.Cut(TargetScope(include = listOf(right)))),
                )
            }
            .updating(FeatureId("F2")) { it.copy(suppressed = true) }
        val evaluation = Evaluator().evaluate(listed)
        val outcome = assertIs<FeatureOutcome.Failed>(evaluation.outcomes.getValue(cut))
        assertEquals("\"right block\" is not there for it to act on", outcome.problem.message)
        assertTrue(outcome.problem.remedy != null)
    }

    @Test
    fun aNegativeDistanceSweepsTheProfileWhereItIsDrawn() {
        val document = Part()
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "10 mm")).first
            .adding(
                "pocket",
                ExtrudeFeature(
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
        assertNear(40.0 * 40.0 * 10.0 - 10.0 * 20.0 * 4.0, volume(evaluation.solids.getValue(BodyId("F1"))), "the pocket's volume")
    }

    private fun assertNear(expected: Double, actual: Double, what: String = "") {
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what expected $expected, got $actual")
    }
}
