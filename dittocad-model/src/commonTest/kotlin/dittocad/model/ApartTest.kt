package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Derivation
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.pieceId
import dittocad.model.evaluation.pressingOrPulling
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Pieces apart, a property of any feature: what it leaves in pieces that do not touch goes on as one derived volume per
 * piece, each edited on its own on top while edits of what made it still reach it (owner reports 255 and 263).
 */
class ApartTest {
    /** A 30 x 10 x 10 bar, and a slot 10 mm wide cut through its middle, whose feature is [apart] or not. */
    private fun cutInTwo(apart: Boolean, length: String = "30 mm"): Part {
        val bar = ExtrudeFeature(ProfileDefinition.Rectangle(length, "10 mm"), "10 mm")
        val slot = ExtrudeFeature(
            ProfileDefinition.Rectangle("10 mm", "30 mm"),
            "5 mm",
            origin = listOf("10 mm", "-10 mm", "-1 mm"),
            operation = Operation.Cut(),
            extent = Extent.ThroughAll(Direction.ALONG),
        )
        val part = Part().adding("bar", bar).first.adding("slot", slot).first
        return part.updating(FeatureId("F2")) { it.copy(apart = apart) }
    }

    private val slot = FeatureId("F2")
    private val left = pieceId(slot, BodyId("F1"), null, 1)
    private val right = pieceId(slot, BodyId("F1"), null, 2)

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems.map { it.message })
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation, body: BodyId) = MassProperties.of(evaluation.bodies.getValue(body)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    /**
     * A volume already in pieces, as a bearing a file writes as its races and balls, stays one volume under a cut kept
     * apart that parts none of it: a notch in one piece leaves it in as many pieces as it stood in (RC buggy's bearing).
     */
    @Test
    fun aVolumeAlreadyInPiecesStaysOneWhereACutPartsNoneOfIt() {
        val notch = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "4 mm"),
            "3 mm",
            origin = listOf("25 mm", "3 mm", "8 mm"),
            operation = Operation.Cut(),
        )
        val (part, id) = cutInTwo(apart = false).adding("notch", notch)
        val notched = evaluate(part.updating(id) { it.copy(apart = true) })
        assertEquals(setOf(BodyId("F1")), notched.bodies.keys, "still the one volume, in its two pieces")
        assertEquals(2, notched.bodies.getValue(BodyId("F1")).shells.size)
        assertNear(2000.0 - 32.0, volume(notched, BodyId("F1")), "the notch taken out of it")
    }

    @Test
    fun togetherTheBarCutInTwoStaysOneVolumeAndApartItIsTwo() {
        val together = evaluate(cutInTwo(apart = false))
        assertEquals(setOf(BodyId("F1")), together.bodies.keys)
        assertEquals(2, together.bodies.getValue(BodyId("F1")).shells.size)
        val apart = evaluate(cutInTwo(apart = true))
        assertEquals(setOf(left, right), apart.bodies.keys, "one volume per piece, in order along x")
        assertNear(1000.0, volume(apart, left), "the piece left of the slot")
        assertNear(1000.0, volume(apart, right), "and right of it")
        assertTrue(apart.bodies.getValue(left).bounds.max.x < apart.bodies.getValue(right).bounds.min.x)
        assertEquals(Derivation(BodyId("F1"), slot, null, 1, 2), apart.derived[left])
        val done = assertIs<FeatureOutcome.Done>(apart.outcomes[slot])
        assertEquals(listOf(left, right), done.created)
        assertEquals(listOf(BodyId("F1")), done.removed)
        assertEquals(listOf("bar 1", "bar 2"), listOf(left, right).map { Names.ofBody(cutInTwo(true), it, apart.derived) })
    }

    @Test
    fun aVolumeInOnePieceStaysAsItIs() {
        val whole = Part().adding("bar", ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "10 mm"), "10 mm")).first
            .updating(FeatureId("F1")) { it.copy(apart = true) }
        assertEquals(setOf(BodyId("F1")), evaluate(whole).bodies.keys)
    }

    @Test
    fun aPieceIsEditedOnItsOwnAndTheSourcesEditsStillReachIt() {
        val (pulled, _) = cutInTwo(apart = true).pressingOrPulling(FaceName("F1.top"), "5 mm", body = right)
        val evaluation = evaluate(pulled)
        assertNear(1000.0, volume(evaluation, left), "the left piece as it was")
        assertNear(1500.0, volume(evaluation, right), "the right piece pulled 5 mm higher, alone")
        val longer =
            evaluate(
                pulled.updating(FeatureId("F1")) {
                    it.copy(
                        definition = (it.definition as ExtrudeFeature).copy(
                            profile = ProfileDefinition.Rectangle("40 mm", "10 mm"),
                        ),
                    )
                },
            )
        assertNear(2000.0 * 1.5 + 0.0, volume(longer, right), "the bar made longer reaches the right piece, its pull on top")
        assertNear(1000.0, volume(longer, left), "and leaves the left piece as it was")
    }

    @Test
    fun aFeatureApartSavesAndReadsBack() {
        val document = Document.of(cutInTwo(apart = true))
        assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(document)))
        assertTrue("\"apart\": true" in DocumentFormat.encode(document) || "\"apart\":true" in DocumentFormat.encode(document))
    }
}
