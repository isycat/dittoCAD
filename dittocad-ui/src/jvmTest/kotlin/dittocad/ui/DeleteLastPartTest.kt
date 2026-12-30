package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.PartId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Deleting a document's last part (UX-51) keeps the part intact with no undo step or dirty state and shows a clear
 * notice explaining why, while deleting one of two or more parts still deletes it normally.
 */
@OptIn(ExperimentalTestApi::class)
class DeleteLastPartTest {
    @Test
    fun deletingTheLastPartByKeyKeepsItAndPostsNotice() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        val only = session.document.parts.single().id
        val steps = session.historyLength
        session.view.select(Selection.Part(only))

        assertTrue(workspace.runKeys("Delete"), "Delete key is handled on the last part")
        assertEquals(listOf(only), session.document.parts.map { it.id }, "last part stays")
        assertEquals(steps, session.historyLength, "no undo step added")
        assertFalse(session.dirty, "document stays clean")
        assertEquals(
            Notice(Language.spoken.cannotDeleteLastPart(), failed = false),
            workspace.notices.of(Tab.Part(session)),
            "notice explains why the last part was kept",
        )
        assertNull(session.view.announced, "no duplicate or misleading heads-up announcement")
    }

    @Test
    fun deletingTheLastPartByCommandKeepsItAndPostsNotice() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        val only = session.document.parts.single().id
        val steps = session.historyLength
        session.view.select(Selection.Part(only))

        assertFalse(workspace.available(Commands.DELETE), "Delete stays unavailable on the last part")
        assertFalse(workspace.runCommand(Commands.DELETE), "Delete command refuses the last part")
        assertEquals(listOf(only), session.document.parts.map { it.id }, "last part stays")
        assertEquals(steps, session.historyLength, "no undo step added")
        assertFalse(session.dirty, "document stays clean")
        assertEquals(
            Notice(Language.spoken.cannotDeleteLastPart(), failed = false),
            workspace.notices.of(Tab.Part(session)),
        )
    }

    @Test
    fun deletingAnAssemblyHoldingTheOnlyPartKeepsItAndPostsNotice() {
        val assemblyId = AssemblyId("A1")
        val partId = PartId("P1")
        val document = Document(
            parts = listOf(Part(id = partId, name = "Part 1", assembly = assemblyId)),
            nextPart = 2,
            assemblies = listOf(Assembly(assemblyId, "Assembly 1", null, place = 1)),
            nextAssembly = 2,
        )
        val session = Session(document, "one-assembly")
        val workspace = Workspace(session)
        val steps = session.historyLength
        session.view.select(Selection.Assembly(assemblyId))

        assertTrue(workspace.runKeys("Delete"))
        assertEquals(listOf(partId), session.document.parts.map { it.id }, "sole part stays")
        assertEquals(listOf(assemblyId), session.document.assemblies.map { it.id }, "assembly holding sole part stays")
        assertEquals(steps, session.historyLength, "no undo step added")
        assertFalse(session.dirty, "document stays clean")
        assertEquals(
            Notice(Language.spoken.cannotDeleteLastPart(), failed = false),
            workspace.notices.of(Tab.Part(session)),
        )
    }

    @Test
    fun deletingOneOfTwoPartsDeletesNormallyAndDeletingAllPostsNotice() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        val first = session.document.parts.single().id
        session.addPart()
        val second = session.active
        session.addPart()
        val third = session.active

        // Deleting one of 3 parts works normally without a notice.
        session.view.select(Selection.Part(first))
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertEquals(listOf(second, third), session.document.parts.map { it.id })
        assertNull(workspace.notices.of(Tab.Part(session)), "no notice when deleting a non-last part")

        // Selecting all remaining parts deletes all but the last and explains why one stayed.
        session.view.select(Selection.Rows(listOf(Selection.Part(second), Selection.Part(third))))
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertEquals(listOf(third), session.document.parts.map { it.id }, "last part kept")
        assertEquals(
            Notice(Language.spoken.cannotDeleteLastPart(), failed = false),
            workspace.notices.of(Tab.Part(session)),
        )
    }

    @Test
    fun removingTheLastPartDirectlyKeepsItAndAnnouncesWhy() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val only = session.document.parts.single().id
        val steps = session.historyLength

        session.removePart(only)
        assertEquals(listOf(only), session.document.parts.map { it.id }, "last part stays")
        assertEquals(steps, session.historyLength, "no undo step added")
        assertFalse(session.dirty, "document stays clean")
        assertEquals(Language.spoken.cannotDeleteLastPart(), session.view.announced?.name)
    }

    @Test
    fun deletingTheLastPartShowsNoticeBannerInTheWindow() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithTag(PART_ROW).performClick()
        waitForIdle()
        assertTrue(workspace.runKeys("Delete"))
        waitForIdle()
        onNodeWithTag(NOTICE).assertExists()
        onNodeWithText(Language.spoken.cannotDeleteLastPart()).assertExists()
        assertEquals(1, session.document.parts.size)
        assertFalse(session.dirty)
    }
}
