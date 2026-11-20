package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ctrl held looks under a tool that acts on volumes already there (report 648), and only there: in the edit context of
 * a code block, which makes its own volume, it hides nothing (owner, 2026-11-20: the block vanished while Ctrl was held).
 */
class PeekMakesNothingVanishTest {
    private val source = "volume(\"b\", box(40.mm, 30.mm, 20.mm))\n"

    @Test
    fun ctrlHeldInACodeBlocksEditContextKeepsItDrawn() {
        val (part, code) = Part().adding("b", CodeFeature(source))
        val session = Session(part, "code")
        session.view.enter(null, code)
        assertFalse(session.view.peekable, "nothing is under what the block makes")
        session.view.peeking = true
        assertFalse(session.view.peeksUnder)
        assertTrue(session.view.shown.faces.any { makerOf(it) == code }, "the block is still drawn")
        assertFalse(Workspace(session).available(Commands.PEEK), "Look under the tool is not offered")
    }

    @Test
    fun aBlendIsStillLookedUnder() {
        val edges = listOf(EdgeReference(FaceReference("F1.bottom"), FaceReference("F1.side0")))
        val (part, round) = Part().adding(
            "b",
            ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm"),
        ).first.adding("round", BlendFeature(edges, "2 mm", BlendShape.FILLET))
        val session = Session(part, "blend")
        session.view.enter(null, round)
        assertTrue(session.view.peekable)
        session.view.peeking = true
        assertTrue(session.view.peeksUnder)
    }
}
