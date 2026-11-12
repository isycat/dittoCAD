package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.pressingOrPulling
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A face pressed into its body or pulled out of it, a piece a later feature split as much as a whole face. */
class FaceMoveTest {
    private val plate = BodyId("F1")

    /** A 70 x 40 x 10 plate, and a slot 10 mm wide through it across its width at x = 30, splitting its top in two. */
    private val slotted = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "10 mm")).first
        .adding(
            "slot",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("10 mm", "40 mm"),
                "-20 mm",
                origin = listOf("30 mm", "0 mm", "15 mm"),
                operation = Operation.Cut(),
            ),
        ).first

    private fun evaluate(document: Part): Evaluation = Evaluator().evaluate(document).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation) = MassProperties.of(evaluation.bodies.getValue(plate)).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    /** The pieces of the plate's top, the left one first. */
    private fun topPieces(evaluation: Evaluation): List<Face> = evaluation.bodies.getValue(plate).faces
        .filter { FaceName("F1.top") in it.origins }
        .sortedBy { it.bounds.min.x }

    private val slottedVolume = 60.0 * 40.0 * 10.0

    @Test
    fun aWholeFacePulledOutGrowsItsBodyAndPushedInShrinksIt() {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
        val pulled = evaluate(block.pressingOrPulling(FaceName("F1.top"), "5 mm").first)
        assertNear(40.0 * 40.0 * 25.0, volume(pulled), "pulled up 5 mm")
        val pushed = evaluate(block.pressingOrPulling(FaceName("F1.top"), "-5 mm").first)
        assertNear(40.0 * 40.0 * 15.0, volume(pushed), "pushed down 5 mm")
    }

    /** The owner's report: dragging one piece of a face a cut split moves that piece alone. */
    @Test
    fun onePieceOfASplitFaceMovesAloneAndTheFaceByItsOwnNameMovesWhole() {
        val pieces = topPieces(evaluate(slotted))
        assertEquals(2, pieces.size, "${pieces.map { it.name }}")
        val left = pieces.first().name
        val (document, pull) = slotted.pressingOrPulling(left, "5 mm")
        val evaluation = evaluate(document)
        assertNear(slottedVolume + 30.0 * 40.0 * 5.0, volume(evaluation), "the left piece alone raised 5 mm")
        val raised = topPieces(evaluate(slotted.pressingOrPulling(FaceName("F1.top"), "5 mm").first))
        assertEquals(2, raised.size, "pulling the whole face moves both pieces, still two: ${raised.map { it.name }}")
        assertNear(
            slottedVolume + 60.0 * 40.0 * 5.0,
            volume(evaluate(slotted.pressingOrPulling(FaceName("F1.top"), "5 mm").first)),
            "both pieces raised",
        )
        assertEquals(pull, document.faceMoving(left), "dragging the moved face again changes it")
        assertEquals(null, document.faceMoving(pieces.last().name), "the other piece is another face to move")
    }

    @Test
    fun aPieceIsMovedAfterTheFeatureThatSplitItWhicheverWasAddedFirst() {
        val left = topPieces(evaluate(slotted)).first().name
        val plateOnly = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "10 mm")).first
        val (withPull, pull) = plateOnly.pressingOrPulling(left, "-4 mm")
        val document = withPull.adding("slot", slotted.feature(FeatureId("F2")).definition).first
        // The slot is F3 here, so the piece's name, which names the slot's face as F2, is renamed to match.
        val renamed = document.updating(pull) {
            it.copy(definition = FaceMoveFeature(FaceReference(left.value.replace("F2.", "F3.")), "-4 mm"))
        }
        val evaluation = evaluate(renamed)
        assertTrue(evaluation.order.indexOf(FeatureId("F3")) < evaluation.order.indexOf(pull), "${evaluation.order}")
        assertNear(slottedVolume - 30.0 * 40.0 * 4.0, volume(evaluation), "the left piece pushed down 4 mm")
    }

    @Test
    fun aDistanceOfNothingLeavesTheBodyAsItIsAndAFaceThatIsGoneSaysSo() {
        val still = evaluate(slotted.pressingOrPulling(topPieces(evaluate(slotted)).first().name, "0 mm").first)
        assertNear(slottedVolume, volume(still), "unchanged, as a drag starts")
        val (gone, pull) = slotted.pressingOrPulling(FaceName("F9.top"), "5 mm")
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(gone).outcomes[pull]).problem
        assertTrue("is not there" in problem.message, problem.message)
    }

    @Test
    fun aPressPullIsSavedAsWritten() {
        val document = slotted.pressingOrPulling(FaceName("F1.top~[F2.side0]#0"), "thickness / 2").first
        val text = DocumentFormat.encode(Document.of(document))
        assertTrue("\"kind\": \"press-pull\"" in text, text)
        assertEquals(document, DocumentFormat.decode(text).parts.single())
    }
}
