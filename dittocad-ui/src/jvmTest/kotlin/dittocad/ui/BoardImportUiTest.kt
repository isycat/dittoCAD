package dittocad.ui

import dittocad.model.document.BoardLink
import dittocad.model.document.BoardSource
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.linkedBoards
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.shown
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BoardImportUiTest {
    private class Projects(private val file: String) : PlacedFiles {
        private val contents = byteArrayOf(-1, 0)
        var sources = emptyList<BoardSource>()
        val requests = mutableListOf<List<BoardLink>>()
        override val boards = BoardReader { bytes, selection ->
            assertContentEquals(contents, bytes)
            requests += selection
            sources
        }

        override suspend fun pick(): OpenedFile? = null

        override suspend fun pickImport() = read(file)

        override suspend fun read(place: String) = OpenedFile.of(place.substringAfterLast('/'), contents, place)

        override suspend fun choose(name: String, forms: List<FileForm>, onGitHub: Boolean): SaveChoice? = null

        override suspend fun chooseFolder(title: String): String? = null

        override fun placeIn(folder: String, name: String, form: FileForm): String = "$folder/$name.${form.extension}"

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null
    }

    private val file = "controller.dittotrace"
    private val files = Projects(file)
    private val start = Document()
    private val session = Session(start, "assembly")
    private val workspace = Workspace(session, RunPreferences(), files)
    private val partFiles = checkNotNull(workspace.files)
    private val control = BoardLink("control")
    private val small = BoardLink("control", "small")

    private fun board(depth: String, link: BoardLink = control): BoardSource {
        val base = PartId("P1")
        val plug = PartId("P2")
        val outline = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "5 mm"), depth)
        val plate = Part(base, "Board").adding("Outline", outline).first
        val source = Document(parts = listOf(plate, Part(plug, "Plug")), nextPart = 3)
        return BoardSource(link.board, link.variant, source, base, mapOf(plug to "plug-id"))
    }

    private fun depthOf(id: PartId) = session.resultOf(id).evaluation.bodies.values.single().bounds.let { it.maxZ - it.minZ }

    @Test
    fun aBoardReadReportsTheFileAndReasonUnlessCancelled() = runBlocking {
        val picked = files.read(file)
        val damaged = object : DocumentFiles by files {
            override val boards = BoardReader { _, _ -> throw IllegalArgumentException("Missing outline") }
        }
        val failure = assertFailsWith<FileFailure> { damaged.readBoards(picked, emptyList()) }
        assertEquals("$file: Missing outline", failure.message)
        val named = OpenedFile.of("power.revB.DITTOtrace", checkNotNull(picked.bytes), place = null)
        val browserFailure = assertFailsWith<FileFailure> { damaged.readBoards(named, emptyList()) }
        assertEquals("power.revB.DITTOtrace: Missing outline", browserFailure.message)
        val stopped = object : DocumentFiles by files {
            override val boards = BoardReader { _, _ -> throw CancellationException("Import cancelled") }
        }
        val cancelled = assertFailsWith<CancellationException> { stopped.readBoards(picked, emptyList()) }
        assertEquals("Import cancelled", cancelled.message)
    }

    @Test
    fun importAndRefreshEachUndoAsOneBoard() = runBlocking {
        files.sources = listOf(board("1 mm"))
        partFiles.perform(FileRequest.ImportDocument(session))
        val imported = session.document
        val assembly = imported.assemblies.single()
        assertEquals(Selection.Assembly(assembly.id), session.view.selection)
        val anchor = imported.parts.single { it.from?.board == control }.id
        val plug = imported.parts.single { it.from?.board == control.copy(component = "plug-id") }.id
        assertEquals(file, imported.part(anchor).from?.file)
        assertEquals(assembly.id, imported.part(plug).assembly)
        assertTrue(files.requests.single().isEmpty())
        assertEquals(1.0, depthOf(anchor), 1e-9)
        session.changeDocument(imported.removingPart(plug))
        assertSame(imported, session.document)

        files.sources = listOf(board("2 mm"))
        partFiles.perform(FileRequest.RefreshImports(session))
        val refreshed = session.document
        assertEquals(listOf(control), files.requests.last())
        assertEquals(2.0, depthOf(anchor), 1e-9)
        assertEquals(imported.part(plug), refreshed.part(plug))
        session.undo()
        assertEquals(imported, session.document)
        assertEquals(1.0, depthOf(anchor), 1e-9)
        session.undo()
        assertEquals(start, session.document)
        assertFalse(session.canUndo)
        session.redo(2)
        assertEquals(refreshed, session.document)
    }

    @Test
    fun lostVariantKeepsTheWholeBoardAndFindFileRelinksItInOneStep() = runBlocking {
        files.sources = listOf(board("1 mm", small))
        partFiles.perform(FileRequest.ImportDocument(session, at = file, board = small))
        assertEquals(listOf(small), files.requests.single())
        val before = session.document
        val anchor = before.parts.single { it.from?.board == small }.id

        files.sources = listOf(board("2 mm"))
        partFiles.perform(FileRequest.RefreshImports(session))
        assertSame(before, session.document)
        assertNotNull(session.importFailureOf(before.part(anchor), partFiles.unreadable) {})
        val moved = "folder/controller.dittotrace"
        files.sources = listOf(board("3 mm", small))
        partFiles.perform(FileRequest.FindImport(session, file, moved))
        assertTrue(partFiles.unreadable.isEmpty())
        assertTrue(session.document.linkedBoards(file).isEmpty())
        assertEquals(listOf(small), session.document.linkedBoards(moved))
        assertEquals(3.0, depthOf(anchor), 1e-9)
        session.undo()
        assertEquals(before, session.document)
    }

    @Test
    fun oneReadUpdatesBothPlacementsOfTheSameBoard() = runBlocking {
        files.sources = listOf(board("1 mm"))
        repeat(2) { partFiles.perform(FileRequest.ImportDocument(session, at = file, board = control)) }
        val before = session.document
        val anchors = before.parts.filter { it.from?.board == control }.map { it.id }
        assertEquals(2, anchors.size)
        files.requests.clear()
        files.sources = listOf(board("2 mm"))
        partFiles.perform(FileRequest.RefreshImports(session))
        assertEquals(listOf(control), files.requests.single())
        anchors.forEach { assertEquals(2.0, depthOf(it), 1e-9) }
        session.undo()
        assertEquals(before, session.document)
    }

    private suspend fun whileReading(edit: () -> Unit): Document = coroutineScope {
        files.sources = listOf(board("2 mm"))
        val picked = files.read(file)
        val release = CountDownLatch(1)
        val held = object : DocumentFiles by files {
            override val boards = BoardReader { bytes, selection ->
                release.await()
                files.boards.read(bytes, selection)
            }
        }
        val refresh = async(start = CoroutineStart.UNDISPATCHED) { session.refreshBoards(held, file, file, picked) }
        val edited = try {
            edit()
            session.document
        } finally {
            release.countDown()
        }
        refresh.await()
        edited
    }

    @Test
    fun aSavedBoardFollowsAnEditMadeWhileReadingIt() = runBlocking {
        files.sources = listOf(board("1 mm"))
        partFiles.perform(FileRequest.ImportDocument(session))
        val anchor = session.document.parts.single { it.from?.board == control }.id
        val other = start.parts.single().id
        val edited = whileReading { session.changeDocument(session.document.updatingPart(other) { it.copy(name = "Cover") }) }
        assertEquals("Cover", session.document.part(other).name)
        assertEquals(2.0, depthOf(anchor), 1e-9)
        session.undo()
        assertEquals(edited, session.document)
    }

    @Test
    fun makingIndependentWhileReadingDoesNotRestoreTheLink() = runBlocking {
        files.sources = listOf(board("1 mm"))
        partFiles.perform(FileRequest.ImportDocument(session))
        val anchor = session.document.parts.single { it.from?.board == control }.id
        val detached = whileReading { session.makeImportsLocal(listOf(anchor)) }
        assertSame(detached, session.document)
        assertTrue(detached.linkedBoards(file).isEmpty())
        assertEquals(1.0, depthOf(anchor), 1e-9)
    }

    @Test
    fun oneReadResolvesTheBoardRegardlessOfOtherParts() = runBlocking {
        files.sources = listOf(board("1 mm"))
        partFiles.perform(FileRequest.ImportDocument(session, at = "/box/$file"))
        val saved = session.saving().savingBoardPaths("/box/case.dittocad")
        val target = FilePath.of("/moved/$file").shown
        for (size in listOf(10, 1_000)) {
            val others = List(size) { Part(PartId("other$it"), "Other $it") }
            val bytes = documentBytes(saved.copy(parts = saved.parts + others), "case", FileForm.PART).first
            val input = OpenedFile.of("case.dittocad", bytes, "/moved/case.dittocad")
            var reads = 0
            val reader = Executor { work ->
                reads++
                work.run()
            }.asCoroutineDispatcher()
            val opened = assertNotNull(partFiles.sessionOf(input, kept = true, reader = reader))
            assertEquals(1, reads)
            assertEquals(listOf(target), opened.document.importedFiles)
            assertEquals(listOf(control), opened.document.linkedBoards(target))
        }
    }

    @Test
    fun movingTheDesignFolderMovesOnlyBoardsWithinIt() = runBlocking {
        files.sources = listOf(board("1 mm"))
        val source = "/box/boards/$file"
        val neighbour = "/box-two/$file"
        partFiles.perform(FileRequest.ImportDocument(session, at = source))
        partFiles.perform(FileRequest.ImportDocument(session, at = neighbour))
        val saved = session.saving().savingBoardPaths("/box/case.dittocad")
        val portable = "./boards/$file"
        assertEquals(setOf(portable, neighbour), saved.importedFiles.toSet())
        assertEquals(setOf(source, neighbour), session.document.importedFiles.toSet())
        val bytes = documentBytes(saved, "case", FileForm.PART).first
        val moved = partFiles.keptDocument(OpenedFile.of("case.dittocad", bytes, "/elsewhere/case.dittocad"))
        val found = FilePath.of("/elsewhere/boards/$file").shown
        assertEquals(setOf(found, neighbour), moved.importedFiles.toSet())
        assertEquals(listOf(control), moved.linkedBoards(found))
        assertEquals(listOf(control), moved.linkedBoards(neighbour))
    }

    @Test
    fun aLocalBoardPathCannotEscapeItsDesignFolder() = runBlocking {
        files.sources = listOf(board("1 mm"))
        partFiles.perform(FileRequest.ImportDocument(session, at = "./../$file"))
        val failure = assertFailsWith<FileFailure> { session.document.openingBoardPaths("/box/case.dittocad") }
        assertTrue(failure.message.orEmpty().contains(file))
    }

    @Test
    fun ambiguousImportLeavesTheAssemblyAndUndoHistoryAlone() = runBlocking {
        files.sources = listOf(board("1 mm"), board("2 mm", small))
        partFiles.perform(FileRequest.ImportDocument(session))
        assertTrue(assertNotNull(workspace.notices.of(workspace.shown)).failed)
        assertEquals(start, session.document)
        assertFalse(session.canUndo)
    }
}
