package dittocad.ui

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A mirror is a linked instance and unlinks as any instance does (owner, 2026-11-16), by the app's Unlink. */
class MirrorUnlinkUiTest {
    @Test
    fun unlinkOnAMirrorMakesItACopyOfItsOwnInOneUndoStep() {
        val (made, block) = Part().adding(
            "block",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("20 mm", "0 mm", "0 mm")),
        )
        val (part, mirror) = made.adding("mirror", MirrorFeature(block, PlaneReference.Principal()))
        val session = Session(part, "mirror")
        val workspace = Workspace(session)
        session.view.select(Selection.Feature(mirror))
        assertTrue(Commands.UNLINK in workspace.selectionActions().map { it.id }, "a mirror offers Unlink")
        val steps = session.undoSteps.size
        assertTrue(workspace.runCommand(Commands.UNLINK))
        assertTrue(session.part.feature(mirror).definition is ExtrudeFeature, "a copy of the block, reflected")
        assertEquals(steps + 1, session.undoSteps.size)
        assertEquals(emptyList(), session.evaluation.problems)
    }
}
