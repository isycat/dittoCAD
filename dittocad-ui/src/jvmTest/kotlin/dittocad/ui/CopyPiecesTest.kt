package dittocad.ui

import dittocad.model.document.ElementLink
import dittocad.model.document.FeatureId
import dittocad.model.document.PartLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Parts, elements with all they hold, and volumes copy and paste as a sketch's elements do (regression case 239). A part
 * or an element pasted in the document it was copied from is a linked instance of it (owner, 2026-11-18); pasted in
 * another, a copy of its own.
 */
class CopyPiecesTest {
    private val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
    private val bracket = checkNotNull(workspace.front)

    private fun copyThenPaste() {
        assertTrue(workspace.runCommand(Commands.COPY), "copied")
        assertTrue(workspace.runCommand(Commands.PASTE), "pasted")
    }

    @Test
    fun aPartPastesAsAnInstanceOfItInItsOwnDocument() {
        val source = bracket.active
        bracket.view.select(Selection.Part(source))
        copyThenPaste()
        assertEquals(2, bracket.document.parts.size)
        val copy = bracket.document.parts.last()
        assertEquals(PartLink(source), copy.link, "linked to the part copied")
        assertEquals(Selection.Part(copy.id), bracket.view.selection)
        assertTrue(bracket.resultOf(copy.id).evaluation.problems.isEmpty(), "and it evaluates")
        assertTrue(workspace.runCommand(Commands.PASTE), "pasted again")
        assertEquals(
            listOf(PartLink(source), PartLink(source)),
            bracket.document.parts.drop(1).map {
                it.link
            },
            "each paste one more instance",
        )
    }

    @Test
    fun aPartPastesAsAPartOfItsOwnWithAllItHoldsInAnotherDocument() {
        bracket.view.select(Selection.Part(bracket.active))
        assertTrue(workspace.runCommand(Commands.COPY), "copied")
        workspace.newDocument()
        val other = checkNotNull(workspace.front)
        assertTrue(other !== bracket, "another document in front")
        assertTrue(workspace.runCommand(Commands.PASTE), "pasted")
        val copy = other.document.parts.last()
        assertNull(copy.link, "a part of its own")
        assertEquals(bracket.document.parts.first().features, copy.features, "the same volumes, ids and all")
        assertEquals(Selection.Part(copy.id), other.view.selection)
    }

    @Test
    fun anElementPastesAsAnInstanceOfIt() {
        val boss = bracket.part.elements.single()
        val before = bracket.part
        bracket.view.select(Selection.Element(boss.id))
        copyThenPaste()
        val made = bracket.part.elements.single { it.id != boss.id }
        assertEquals(Selection.Element(made.id), bracket.view.selection)
        assertTrue(made.name != boss.name, "named apart: ${made.name}")
        assertEquals(ElementLink(boss.id), made.link, "linked to the element copied")
        assertTrue(bracket.evaluation.problems.isEmpty(), "${bracket.evaluation.problems}")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(before, bracket.part, "one undo")
    }

    @Test
    fun duplicateStaysACopyOfItsOwnUnderIdsOfItsOwn() {
        val boss = bracket.part.elements.single()
        val before = bracket.part
        bracket.view.select(Selection.Element(boss.id))
        assertTrue(workspace.runCommand(Commands.DUPLICATE))
        val made = bracket.part.elements.single { it.id != boss.id }
        assertNull(made.link, "not linked")
        val copies = bracket.part.features.filter { it.element == made.id }
        assertEquals(2, copies.size, "the disc and the bore")
        assertTrue(copies.none { it.id in before.features.map { f -> f.id } }, "ids of their own")
        assertTrue(bracket.evaluation.problems.isEmpty(), "${bracket.evaluation.problems}")
    }

    @Test
    fun aVolumePastesBesideItsOriginalWithTheSlotsCutInItAlone() {
        bracket.view.select(Selection.Feature(FeatureId("F1")))
        copyThenPaste()
        val element = (bracket.view.selection as? Selection.Element)?.id ?: error("pasted as ${bracket.view.selection}")
        assertEquals(null, bracket.part.elementsById.getValue(element).parent)
        val inside = bracket.part.features.filter { it.element == element }
        assertEquals(bracket.part.feature(FeatureId("F1")).definition, inside.first().definition)
        assertEquals(listOf("plate", "slots"), inside.map { it.name.substringBefore(" ") })
        assertTrue(bracket.evaluation.problems.isEmpty(), "${bracket.evaluation.problems}")
    }

    @Test
    fun pasteAsCopyPastesAnElementAsACopyOfItsOwn() {
        val boss = bracket.part.elements.single()
        bracket.view.select(Selection.Element(boss.id))
        assertTrue(workspace.runCommand(Commands.COPY), "copied")
        assertTrue(workspace.runKeys("Ctrl+Shift+V"), "pasted as a copy")
        val made = bracket.part.elements.single { it.id != boss.id }
        assertNull(made.link, "not linked")
        assertEquals(Selection.Element(made.id), bracket.view.selection)
        assertEquals(2, bracket.part.features.count { it.element == made.id }, "the disc and the bore, copied")
        assertTrue(bracket.evaluation.problems.isEmpty(), "${bracket.evaluation.problems}")
        assertTrue(workspace.runKeys("Ctrl+V"), "then pasted as an instance")
        assertEquals(ElementLink(boss.id), bracket.part.elements.last().link, "Ctrl+V links")
    }

    @Test
    fun pasteAsCopyPastesAPartAsAPartOfItsOwn() {
        val source = bracket.active
        bracket.view.select(Selection.Part(source))
        assertTrue(workspace.runCommand(Commands.COPY), "copied")
        assertTrue(workspace.runCommand(PASTE_AS_COPY), "pasted as a copy")
        val copy = bracket.document.parts.last()
        assertTrue(copy.id != source, "a part more")
        assertNull(copy.link, "a part of its own")
        assertEquals(Selection.Part(copy.id), bracket.view.selection)
    }
}
