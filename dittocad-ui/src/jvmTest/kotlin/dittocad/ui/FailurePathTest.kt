package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.alone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every failure goes one way (owner brief: failures explained in the viewport): what failed, where on the model, why
 * as the model said it, and fixes to click, whether a feature failed, an edit was refused or a reference broke.
 */
class FailurePathTest {
    private fun block(): Session = Session(Part().adding("b", CodeFeature("volume(\"b\", box(40.mm, 30.mm, 20.mm))\n")).first, "block")

    private fun topEdge(session: Session) =
        Pickables(session.view.shown).edges.map { it.key }.first { key -> key.faces.any { it.value.endsWith(".top") } }

    @Test
    fun aFeatureThatFailsSaysWhatWhereAndWhyWithItsFixes() {
        val session = block()
        session.blend(Blended(listOf(topEdge(session))), BlendShape.CHAMFER)
        val chamfer = session.part.features.last()
        session.change(session.part.updating(chamfer.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "500 mm")) })
        val failure = session.failures().single()
        assertEquals("${chamfer.name} failed", failure.what)
        assertEquals(Units.written(session.evaluation.problems.single().said), failure.why, "why, as the model said it, nothing added")
        assertTrue(failure.at.isNotEmpty() || failure.faces.isNotEmpty(), "where on the model")
        assertEquals(
            // The likeliest fix first, then the feature's own actions; no Undo, and no fix that only opens its value,
            // which Edit does already.
            listOf(
                // A box's edge runs on into none: no tangent edges to add.
                LARGEST to FixRole.FIX,
                "Edit ${chamfer.name}" to FixRole.EDIT,
                "Suppress ${chamfer.name}" to FixRole.SUPPRESS,
                "Delete ${chamfer.name}" to FixRole.DELETE,
            ),
            failure.fixes.map { it.label to it.role },
        )
        failure.fixes.single { it.label == "Edit ${chamfer.name}" }.apply()
        assertEquals(Opening(chamfer.id, SizeField.DISTANCE), session.view.opening, "its distance open to type")
        session.failures().single().fixes.single { it.label == "Suppress ${chamfer.name}" }.apply()
        assertEquals(emptyList(), session.failures(), "suppressed, nothing fails")
    }

    @Test
    fun aBlendFailingAsItIsMadeStaysOpenToBePutRightAndCancelTakesItAway() {
        // Report 637: a failed fillet still lets the user chain select.
        val small = Session(Part().adding("b", CodeFeature("volume(\"b\", box(0.5.mm, 0.5.mm, 0.5.mm))\n")).first, "small")
        val before = small.document
        small.blend(Blended(listOf(topEdge(small))), BlendShape.CHAMFER)
        val chamfer = small.part.features.last().id
        val failed = small.failures().single()
        assertEquals("Chamfer failed", failed.what, "kept, failing, and said so")
        assertTrue(!failed.why.isNullOrBlank(), "why it fails")
        assertEquals(chamfer, small.view.operation, "its tool still open, to pick more or type a smaller size")
        small.cancelTool()
        assertEquals(before, small.document, "cancelled, as if never made")
        assertEquals(emptyList(), small.failures())
    }

    @Test
    fun aReferenceBrokenBySuppressingWhatMadeItIsMendedByApplyingThatAgain() {
        val (part, made) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val about = RotationAxis.Edge(EdgeReference(FaceReference("F1.top"), FaceReference("F1.side0")))
        val session = Session(part.adding("turn", FaceRotation(FaceReference("F1.top"), about, "10 deg").alone()).first, "turned")
        session.update(made) { it.copy(suppressed = true) }
        val broken = session.failures().single()
        assertEquals("turn failed", broken.what)
        assertTrue("is not there" in broken.why.orEmpty(), "why: ${broken.why}")
        broken.fixes.first { it.label == "Apply block again" }.apply()
        assertEquals(emptyList(), session.failures(), "the face back, the turn made")
    }

    @Test
    fun aDistanceThatCannotBeSetIsRefusedSayingWhy() {
        val session = block()
        session.refuse(
            dittocad.model.evaluation.Problem("Distance cannot be 5 mm: nothing that sizes the face moves it along this distance"),
        )
        val refused = session.failures().single()
        assertTrue(refused.why.orEmpty().startsWith("Distance cannot be 5 mm"), "${refused.why}")
        session.view.select(Selection.Empty)
        assertEquals(emptyList(), session.failures(), "gone with the next pick")
    }
}
