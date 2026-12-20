package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A blend along an edge a slot interrupts (the reference block on a plate, 2026-11-11). */
class InterruptedBlendTest {
    private val plate = Part().adding(
        "plate",
        ExtrudeFeature(ProfileDefinition.Rectangle("80 mm", "60 mm"), "5 mm", origin = listOf("-20 mm", "-20 mm", "-5 mm")),
    ).first
    private val blocked = plate.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "20 mm"))
    private val block = BodyId.of(blocked.second)
    private val name = blocked.second.value
    private val topFront = EdgeReference(FaceReference("$name.side0"), FaceReference("$name.top"))

    private fun slotted(part: Part): Part = part.adding(
        "slot",
        ExtrudeFeature(
            ProfileDefinition.Rectangle("10 mm", "10 mm"),
            "-30 mm",
            origin = listOf("15 mm", "-5 mm", "25 mm"),
            operation = Operation.Cut(),
        ),
    ).first.adding(
        "slot end",
        ExtrudeFeature(
            ProfileDefinition.Circle("5 mm"),
            "-30 mm",
            origin = listOf("20 mm", "5 mm", "25 mm"),
            operation = Operation.Cut(),
        ),
    ).first

    private fun chamfered(part: Part): Part = part.adding("chamfer", BlendFeature(listOf(topFront), "2 mm", BlendShape.CHAMFER)).first

    private val expected = 40.0 * 20.0 * 20.0 - (10.0 * 5.0 + PI * 25.0 / 2) * 20.0 - 2.0 * 30.0

    private fun assertChamferedEachSide(evaluation: Evaluation, what: String) {
        assertEquals(emptyList(), evaluation.problems, what)
        val body = evaluation.solids.getValue(block)
        assertEquals(emptyList(), BodyCheck.findings(body), what)
        val volume = MassProperties.of(body).volume
        assertTrue(abs(volume - expected) <= 1e-6 * expected, "$what: expected $expected, got $volume")
    }

    @Test
    fun theChamferStopsAtTheSlotsWallsWhicheverWasMadeFirst() {
        assertChamferedEachSide(Evaluator().evaluate(chamfered(slotted(blocked.first))), "the slot, then the chamfer")
        assertChamferedEachSide(Evaluator().evaluate(slotted(chamfered(blocked.first))), "the chamfer, then the slot")
    }

    @Test
    fun aSlotCutAfterTheChamferWasMadeIsChamferedAnewFromWhatIsKept() {
        val evaluator = Evaluator()
        evaluator.evaluate(chamfered(blocked.first))
        assertChamferedEachSide(evaluator.evaluate(slotted(chamfered(blocked.first))), "the slot added to a chamfered block")
        val other = Evaluator()
        other.evaluate(slotted(blocked.first))
        assertChamferedEachSide(other.evaluate(chamfered(slotted(blocked.first))), "the chamfer added to a slotted block")
    }

    /**
     * An edge lies where its faces do (the reference rule, 2026-11-11): a chamfer of the top front edge comes after the
     * pull that raises the top, even where the pull's priority would put it later, so the chamfer is on the raised edge.
     */
    @Test
    fun aChamferComesAfterThePullThatMovesItsEdgesFaceWhateverThePriorities() {
        val (chamferedFirst, _) = blocked.first.adding("chamfer", BlendFeature(listOf(topFront), "2 mm", BlendShape.CHAMFER))
        val (pulled, pull) = chamferedFirst.adding("taller", FaceMoveFeature(FaceReference("$name.top"), "15 mm", block))
        val later = pulled.updating(pull) { it.copy(priority = 1) }
        listOf(pulled, later).forEach { part ->
            val evaluation = Evaluator().evaluate(part)
            assertEquals(emptyList(), evaluation.problems)
            assertEquals(
                pull,
                evaluation.order.first {
                    it == pull || part.feature(it).definition is BlendFeature
                },
                "the pull first",
            )
            val volume = MassProperties.of(evaluation.solids.getValue(block)).volume
            assertTrue(
                abs(volume - (40.0 * 20.0 * 35.0 - 2.0 * 40.0)) <= 1e-6,
                "a block 35 mm tall, chamfered along its raised edge: $volume",
            )
        }
    }
}
