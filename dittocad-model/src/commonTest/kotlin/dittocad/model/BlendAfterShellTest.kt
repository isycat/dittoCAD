package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A blend made after a shell of the same body applies after it, as its edge lies on the shelled body (owner report
 * 367); one made before it keeps its place, so the shell hollows what it rounded.
 */
class BlendAfterShellTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val bottomEdge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.bottom"))
    private val topEdge = EdgeReference(FaceReference("F1.side0"), top)

    @Test
    fun aChamferMadeAfterAShellAppliesAfterIt() {
        val part = Part().adding("block", block).first
            .adding("shell", ShellFeature("2 mm", open = listOf(top))).first
            .adding("chamfer", BlendFeature(listOf(bottomEdge), "1 mm", BlendShape.CHAMFER)).first
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf("F1", "F2", "F3"), evaluation.order.map { it.value })
    }

    @Test
    fun aChamferSuppressedAndAppliedAgainKeepsItsPlaceAfterTheShell() {
        val part = Part().adding("block", block).first
            .adding("shell", ShellFeature("2 mm", open = listOf(top))).first
            .adding("chamfer", BlendFeature(listOf(bottomEdge), "1 mm", BlendShape.CHAMFER)).first
        val chamfer = part.features.last().id
        val suppressed = part.updating(chamfer) { it.copy(suppressed = true) }
        assertEquals(listOf("F1", "F2"), Evaluator().evaluate(suppressed).order.map { it.value })
        val applied = suppressed.updating(chamfer) { it.copy(suppressed = false) }
        val evaluation = Evaluator().evaluate(applied)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf("F1", "F2", "F3"), evaluation.order.map { it.value })
    }

    @Test
    fun aShellMadeAfterAFilletHollowsWhatItRounded() {
        val part = Part().adding("block", block).first
            .adding("round", BlendFeature(listOf(topEdge), "3 mm")).first
            .adding("shell", ShellFeature("2 mm", open = listOf(top))).first
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf("F1", "F2", "F3"), evaluation.order.map { it.value })
    }
}
