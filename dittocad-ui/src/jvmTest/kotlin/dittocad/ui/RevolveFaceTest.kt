package dittocad.ui

import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A flat face picked offers Revolve, as a sketch's profile does (owner, 2026-11-20): about one of its own straight edges. */
class RevolveFaceTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(session)

    @Test
    fun aFlatFaceOffersRevolveAndTurnsAboutOneOfItsEdges() {
        val side = session.scene.faces.first { it.body == "F1" && it.face.name.value.startsWith("F1.side0") }
        session.view.select(Selection.Faces(listOf(side)))
        val bar = workspace.commands.filter { it.onBar(workspace) }.map { it.id }
        assertTrue(SketchCommands.REVOLVE in bar, "Revolve offered for a flat face: $bar")
        assertTrue(SketchCommands.SWEEP in bar, "and Sweep")
        val before = session.part.features.size
        assertTrue(workspace.runCommand(SketchCommands.REVOLVE))
        assertEquals(before + 1, session.part.features.size)
        val made = assertIs<RevolveFeature>(session.part.features.last().definition)
        assertIs<ProfileDefinition.Face>(made.profile, "linked to the face")
        assertIs<RevolveAxis.About>(made.axis, "about an edge of it")
        assertEquals(emptyList(), session.evaluation.problems)
    }
}
