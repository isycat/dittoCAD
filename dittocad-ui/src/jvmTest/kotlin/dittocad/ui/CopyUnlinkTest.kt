package dittocad.ui

import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A pattern's copy is unlinked into a feature of its own as any link is: by Unlink or Ctrl+Shift+G on its volume at
 * once, or picked from the pattern's list of copies; it stays where it stood, as one undo step.
 */
class CopyUnlinkTest {
    /** A 10 mm cube repeated three times 20 mm along X: copies 2 and 3. */
    private fun row(): Triple<Workspace, Session, FeatureId> {
        val (cubed, cube) = Part().adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"))
        val (part, pattern) = cubed.adding("row", PatternFeature(cube, Placement.Along(Axis.X, "20 mm"), "3"))
        val session = Session(part, "row")
        return Triple(Workspace(session), session, pattern)
    }

    @Test
    fun ctrlShiftGOnACopysVolumeUnlinksItAtOnceWhereItStood() {
        val (workspace, session, pattern) = row()
        val copy = BodyId.of(pattern, "3")
        val bounds = session.evaluation.bodies.getValue(copy).bounds
        session.view.select(Selection.Body(copy))
        assertTrue(workspace.runKeys("Ctrl+Shift+G"))
        val made = session.part.features.last { it.id != pattern }.takeIf { it.name == "cube 3" }
        val id = BodyId.of(checkNotNull(made) { "the copy is a feature of its own" }.id)
        assertEquals(bounds, session.evaluation.bodies.getValue(id).bounds, "it stands where it stood")
        assertTrue(copy !in session.evaluation.bodies)
        assertEquals(Selection.Body(id), session.view.selection, "its volume stays selected")
        assertEquals("Unlink copy 3 of row", session.undoSteps.first())
        session.undo()
        assertTrue(copy in session.evaluation.bodies, "one undo takes it back")
    }

    @Test
    fun aPatternListsItsCopiesAndAllLinksUnlinksEvery() {
        val (workspace, session, pattern) = row()
        session.view.select(Selection.Feature(pattern))
        assertEquals(listOf("row: copy 2", "row: copy 3"), session.linkChoices(pattern).map { it.label })
        assertTrue(workspace.runKeys("Ctrl+Shift+G"))
        assertTrue(session.view.choosingLink, "the list is open, nothing cut yet")
        session.view.choosingLink = false
        session.unlink(pattern)
        assertEquals(listOf("cube", "row", "cube 2", "cube 3"), session.part.features.map { it.name })
        assertEquals(emptyList(), session.unlinkableCopies(pattern))
        assertEquals("Unlink 2 copies of row", session.undoSteps.first())
    }
}
