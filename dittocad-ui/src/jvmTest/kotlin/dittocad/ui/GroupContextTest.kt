package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §7: pressing the number of the group selected already frames it, first entering the lowest edit
 * context that holds everything in the group where another is open (owner, 2026-12-02): the boss's element for faces
 * made in it, the part for faces made in it and outside it, the document looked at whole for a group of parts.
 */
class GroupContextTest {
    private val bracket = Session(BracketModel.document(), BracketModel.TITLE)
    private val workspace = Workspace(bracket)
    private val view = bracket.view
    private val boss = ElementId("E1")

    private fun faceOf(feature: String) =
        bracket.scene.faces.first { makerOf(it.face.name) == bracket.part.features.first { f -> f.name == feature }.id }

    @Test
    fun aGroupMadeInAnElementIsFramedInThatElement() {
        val disc = Selection.Faces(listOf(faceOf("disc")))
        view.select(disc)
        workspace.runKeys("Ctrl+1")
        view.select(Selection.Empty)
        workspace.runKeys("1")
        assertNull(view.editing, "selected, nothing entered yet")
        workspace.runKeys("1")
        assertEquals(boss, view.editing, "the boss, where the disc was made, entered")
        assertEquals(disc, view.selection, "the group still selected")
        assertEquals(1, bracket.groupShown)
        workspace.runKeys("1")
        assertEquals(boss, view.editing, "pressed again, it stays")
    }

    @Test
    fun aMixedGroupIsFramedInTheLowestContextThatHoldsItAll() {
        val both = Selection.Faces(listOf(faceOf("disc"), faceOf("slots")))
        view.select(both)
        workspace.runKeys("Ctrl+2")
        view.enter(boss)
        workspace.runKeys("2")
        workspace.runKeys("2")
        assertNull(view.editing, "the part holds the disc and the slots both")
        assertTrue(view.inPart)
        assertEquals(both, view.selection)
    }

    @Test
    fun aGroupOfPartsIsFramedWithTheDocumentLookedAtWhole() {
        val part = Selection.Part(bracket.active)
        view.select(part)
        workspace.runKeys("Ctrl+3")
        workspace.runKeys("3")
        workspace.runKeys("3")
        assertFalse(view.inPart, "the document looked at whole")
        assertEquals(part, view.selection)
    }
}
