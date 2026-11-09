package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TargetMode
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.TargetReason
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * An extrusion that intersects: each target keeps only the volume it shares with the swept volume. Targets are found as
 * a cut finds them; one listed or kept in that shares nothing is used up, as a cut uses up what it removes entirely.
 */
class IntersectTest {
    private val block = BodyId("F1")
    private val apart = BodyId("F2")
    private val beside = BodyId("F3")

    /** A 40 mm cube of 20 mm height at the origin, one 40 mm away from it, and one standing against its side at x = 40. */
    private val bodies = Part()
        .adding("block", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
        .adding(
            "apart",
            FeatureDefinition.Extrude(ProfileDefinition.Rectangle("10 mm", "10 mm"), "20 mm", origin = listOf("80 mm", "0 mm", "0 mm")),
        ).first
        .adding(
            "beside",
            FeatureDefinition.Extrude(ProfileDefinition.Rectangle("10 mm", "40 mm"), "20 mm", origin = listOf("40 mm", "0 mm", "0 mm")),
        ).first

    /** A cylinder of [radius] around (20, 20), from below the block to above it, that [operation] applies. */
    private fun cylinder(radius: String, operation: Operation) = FeatureDefinition.Extrude(
        ProfileDefinition.Circle(radius),
        "30 mm",
        origin = listOf("20 mm", "20 mm", "-5 mm"),
        operation = operation,
    )

    private fun volume(evaluation: Evaluation, body: BodyId) = MassProperties.of(evaluation.bodies.getValue(body)).volume

    private fun assertValid(evaluation: Evaluation) {
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun eachTargetKeepsWhatItSharesWithTheVolumeAndBodiesItDoesNotMeetStayAsTheyAre() {
        val (document, intersect) = bodies.adding("round", cylinder("10 mm", Operation.Intersect()))
        val evaluation = Evaluator().evaluate(document)
        assertValid(evaluation)
        assertNear(PI * 10.0 * 10.0 * 20.0, volume(evaluation, block), "the block keeps the cylinder within it")
        assertNear(10.0 * 10.0 * 20.0, volume(evaluation, apart), "the body apart is untouched")
        assertNear(10.0 * 40.0 * 20.0, volume(evaluation, beside), "the body beside it is untouched")
        val done = assertIs<FeatureOutcome.Done>(evaluation.outcomes[intersect])
        assertEquals(listOf(block), done.modified)
        val reasons = done.targets!!.decisions.associate { it.body to it.reason }
        assertEquals(mapOf(block to TargetReason.OVERLAPS, apart to TargetReason.APART, beside to TargetReason.APART), reasons)
        assertTrue(evaluation.tools.containsKey(intersect), "the swept volume stays part of the feature")
    }

    @Test
    fun aBodyListedThatSharesNothingWithTheVolumeIsUsedUp() {
        val listed = TargetScope(TargetMode.LISTED, include = listOf(block, apart))
        val (document, intersect) = bodies.adding("round", cylinder("10 mm", Operation.Intersect(listed)))
        val evaluation = Evaluator().evaluate(document)
        assertValid(evaluation)
        assertEquals(setOf(block, beside), evaluation.bodies.keys, "the listed body apart is used up; the one not listed stays")
        assertEquals(listOf(apart), assertIs<FeatureOutcome.Done>(evaluation.outcomes[intersect]).removed)
    }

    @Test
    fun anIntersectionThatMeetsNoBodyChangesNothingAsACutWouldNot() {
        val (document, intersect) = bodies.adding(
            "far",
            FeatureDefinition.Extrude(
                ProfileDefinition.Circle("5 mm"),
                "10 mm",
                origin = listOf("200 mm", "0 mm", "0 mm"),
                operation = Operation.Intersect(),
            ),
        )
        val evaluation = Evaluator().evaluate(document)
        assertValid(evaluation)
        assertEquals(setOf(block, apart, beside), evaluation.bodies.keys)
        assertEquals(emptyList(), assertIs<FeatureOutcome.Done>(evaluation.outcomes[intersect]).modified)
    }

    /**
     * Intersections apply before cuts, so a cut drawn first still cuts what the intersection keeps; and a cut that would
     * take away all the intersection shares cannot leave the target to be skipped by it.
     */
    @Test
    fun intersectionsApplyBeforeCutsWhicheverWasDrawnFirst() {
        val hole = cylinder("3 mm", Operation.Cut())
        val (withHole, cut) = bodies.adding("hole", hole)
        val (document, intersect) = withHole.adding("round", cylinder("10 mm", Operation.Intersect()))
        val evaluation = Evaluator().evaluate(document)
        assertValid(evaluation)
        assertTrue(evaluation.order.indexOf(intersect) < evaluation.order.indexOf(cut), "${evaluation.order}")
        assertNear(PI * (100.0 - 9.0) * 20.0, volume(evaluation, block), "the ring the round keeps, less the hole")

        val (pinWithHole, wide) = bodies.adding("wide hole", cylinder("5 mm", Operation.Cut()))
        val pinned = pinWithHole.adding("pin", cylinder("2 mm", Operation.Intersect())).first
        val emptied = Evaluator().evaluate(pinned)
        assertValid(emptied)
        assertTrue(block !in emptied.bodies, "the pin keeps a rod the wider hole then removes: nothing is left")
        assertEquals(listOf(block), assertIs<FeatureOutcome.Done>(emptied.outcomes[wide]).removed)
    }

    @Test
    fun anIntersectionIsSavedAsWrittenAndAFileFromANewerFormatIsRefusedByItsVersion() {
        val document = bodies.adding("round", cylinder("10 mm", Operation.Intersect(TargetScope(exclude = listOf(apart))))).first
        val text = DocumentFormat.encode(Document.of(document))
        assertTrue("\"kind\": \"intersect\"" in text, text)
        assertEquals(document, DocumentFormat.decode(text).parts.single())
        val older = DocumentFormat.decode(legacyFile(bodies, 4))
        assertEquals(Document.VERSION, older.version)
        assertEquals(bodies, older.parts.single(), "a version 4 file reads as it was")
        val newer = text.replace(
            "\"version\": ${Document.VERSION}",
            "\"version\": ${Document.VERSION + 1}",
        ).replace("\"intersect\"", "\"unknown\"")
        val refusal = assertFailsWith<IllegalArgumentException> { DocumentFormat.decode(newer) }
        assertTrue("format version ${Document.VERSION + 1}" in refusal.message.orEmpty(), refusal.message)
    }

    /** An evaluation whose request has been superseded stops before the next feature, and keeps only what it used cached. */
    @Test
    fun aSupersededEvaluationStopsBetweenFeatures() {
        val document = bodies.adding("round", cylinder("10 mm", Operation.Intersect())).first
        val evaluator = Evaluator()
        var asked = 0
        assertEquals(null, evaluator.evaluate(document) { ++asked > 2 })
        assertEquals(2, evaluator.computations, "two features applied before the request was superseded")
        val finished = evaluator.evaluate(document)
        assertEquals(document.features.size, evaluator.computations, "the two already computed come from the cache")
        assertEquals(Evaluator().evaluate(document).bodies.keys, finished.bodies.keys)
        assertNear(PI * 10.0 * 10.0 * 20.0, volume(finished, block), "the finished evaluation is whole")
        assertEquals(FeatureId("F4"), finished.order.last())
    }

    /** What each feature made as it left it, before later features acted: what an operation's edit context shows. */
    @Test
    fun eachFeaturesOwnResultIsKeptBesideThePartsEnd() {
        val (withHole, hole) = bodies.adding("hole", cylinder("3 mm", Operation.Cut()))
        val (document, round) = withHole.adding("round", cylinder("10 mm", Operation.Intersect()))
        val evaluation = Evaluator().evaluate(document)
        assertValid(evaluation)
        val made = evaluation.featureBodies.getValue(FeatureId("F1")).getValue(block)
        assertNear(40.0 * 40.0 * 20.0, MassProperties.of(made).volume, "the block as its extrusion made it")
        val rounded = evaluation.featureBodies.getValue(round).getValue(block)
        assertNear(PI * 100.0 * 20.0, MassProperties.of(rounded).volume, "the block as the intersection left it, before the hole")
        assertNear(PI * 100.0 * 30.0, MassProperties.of(evaluation.tools.getValue(round)).volume, "the intersection's own volume")
        assertNear(PI * (100.0 - 9.0) * 20.0, volume(evaluation, block), "the block at the end")
        assertEquals(listOf(block), evaluation.featureBodies.getValue(hole).keys.toList(), "the hole changed the block")
    }
}
