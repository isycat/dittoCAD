package dittocad.ui

import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Parts, elements with all they hold, and volumes copy and paste as a sketch's elements do (owner report 239). */
class CopyPiecesTest {
    private val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
    private val bracket = checkNotNull(workspace.front)

    private fun copyThenPaste() {
        assertTrue(workspace.runCommand(Commands.COPY), "copied")
        assertTrue(workspace.runCommand(Commands.PASTE), "pasted")
    }

    @Test
    fun aPartPastesAsAPartOfItsOwnWithAllItHolds() {
        bracket.view.select(Selection.Part(bracket.active))
        copyThenPaste()
        assertEquals(2, bracket.document.parts.size)
        val copy = bracket.document.parts.last()
        assertEquals(bracket.document.parts.first().features, copy.features, "the same volumes, ids and all")
        assertEquals(Selection.Part(copy.id), bracket.view.selection)
        assertTrue(bracket.resultOf(copy.id).evaluation.problems.isEmpty(), "and it evaluates")
    }

    @Test
    fun anElementPastesWithAllItHoldsUnderIdsOfItsOwnNamingEachOther() {
        val boss = bracket.part.elements.single()
        val before = bracket.part
        bracket.view.select(Selection.Element(boss.id))
        copyThenPaste()
        val made = bracket.part.elements.single { it.id != boss.id }
        assertEquals(Selection.Element(made.id), bracket.view.selection)
        assertTrue(made.name != boss.name, "named apart: ${made.name}")
        val copies = bracket.part.features.filter { it.element == made.id }
        assertEquals(2, copies.size, "the disc and the bore")
        assertTrue(copies.none { it.id in before.features.map { f -> f.id } }, "ids of their own")
        assertTrue(bracket.evaluation.problems.isEmpty(), "${bracket.evaluation.problems}")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(before, bracket.part, "one undo")
    }

    @Test
    fun aVolumePastesBesideItsOriginal() {
        bracket.view.select(Selection.Feature(FeatureId("F1")))
        copyThenPaste()
        val copy = bracket.part.features.last()
        assertEquals(Selection.Feature(copy.id), bracket.view.selection)
        assertEquals(bracket.part.feature(FeatureId("F1")).definition, copy.definition)
        assertEquals(null, copy.element)
    }
}
