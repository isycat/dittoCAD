package dittocad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.model.document.BoardLink
import dittocad.model.document.BoardSource
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.boardAnchor
import dittocad.model.document.linkedBoards
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class BoardRecoveryTest {
    private val file = "Demoboard.dittotrace"
    private val rev = BoardLink("b")
    private val other = BoardLink("a")
    private val absent = AbsentBoards("Demoboard", setOf(rev))
    private val session = Session(Document(), "Case")
    private var saved: BoardSnapshot? = null
    private var reads = 0
    private val files = object : PlacedFiles by DesktopFiles() {
        override val boards = object : BoardReader {
            override fun read(bytes: ByteArray, selection: List<BoardLink>) = checkNotNull(saved).complete()

            override fun snapshotAt(place: String?, bytes: ByteArray, selection: List<BoardLink>): BoardSnapshot {
                reads++
                return checkNotNull(saved)
            }
        }

        override suspend fun read(place: String): OpenedFile {
            if (saved == null) throw FileFailure("File gone", missing = true)
            return OpenedFile.of(place, byteArrayOf(), place)
        }
    }

    private fun board(key: BoardLink, depth: String = "1 mm"): BoardSource {
        val plate = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), depth)
        val base = Part(name = "Rev ${key.board.uppercase()}").adding("Outline", plate).first
        val plug = Part(PartId("P2"), "Plug")
        val document = Document(parts = listOf(base, plug), nextPart = 3)
        return BoardSource(key.board, null, document, base.id, mapOf(plug.id to "J1"))
    }

    private fun projects(choices: List<BoardChoice>, converted: (BoardLink) -> Unit) = object : PlacedFiles by files {
        override suspend fun pickImport() = OpenedFile.of(file, byteArrayOf(), file)

        override val boards = object : BoardReader {
            override fun read(bytes: ByteArray, selection: List<BoardLink>): List<BoardSource> = error("Expected the chosen project")

            override fun projectAt(place: String?, bytes: ByteArray) = BoardProject(choices) { selection ->
                val link = selection.single()
                converted(link)
                BoardSnapshot(listOf(board(link)), choices = choices)
            }
        }
    }

    @Test
    fun onlyAConfirmedBoardIsBuilt() = uiTest {
        val converted = mutableListOf<BoardLink>()
        val choices = listOf(BoardChoice(other, "Rev A"), BoardChoice(rev, "Rev B"))
        val workspace = Workspace(session, documentFiles = projects(choices) { converted += it })
        val requests = assertNotNull(workspace.files)
        val before = session.document
        setContent { DittoTheme { workspace.boardQuestion?.let { BoardQuestionDialog(it) } } }
        for (button in listOf("Cancel", "Import")) {
            coroutineScope {
                val opening = launch { requests.perform(FileRequest.ImportDocument(session)) }
                snapshotFlow { workspace.boardQuestion != null || requests.failure != null }.first { it }
                waitForIdle()
                onNodeWithTag("board-choice").performClick()
                waitForIdle()
                onNodeWithText("Rev B").performClick()
                waitForIdle()
                assertTrue(converted.isEmpty())
                assertSame(before, session.document)
                onNodeWithText(button).performClick()
                opening.join()
            }
            assertNull(requests.failure)
            assertNull(workspace.boardQuestion)
        }
        assertEquals(listOf(rev), converted)
        assertEquals(listOf(rev), session.document.linkedBoards(file))
    }

    @Test
    fun pickingAProjectBuildsOnlyTheBoardRequestedRegardlessOfProjectSize() = uiTest {
        for (size in listOf(10, 1_000)) {
            val converted = mutableListOf<BoardLink>()
            val choices = List(size) { BoardChoice(BoardLink("board$it"), "Board $it") }
            val current = Session(Document(), "Case")
            val workspace = Workspace(current, documentFiles = projects(choices) { converted += it })
            val requests = assertNotNull(workspace.files)
            coroutineScope {
                val opening = launch { requests.perform(FileRequest.ImportDocument(current)) }
                snapshotFlow { workspace.boardQuestion != null || requests.failure != null }.first { it }
                val question = assertNotNull(workspace.boardQuestion)
                assertEquals(size, question.initial.options.size)
                question.answer.complete(question.initial to choices.last().link)
                opening.join()
            }
            assertNull(requests.failure)
            assertEquals(listOf(choices.last().link), converted)
        }
    }

    @Test
    fun theAssemblyAndItsHeadingOpenTheImportedBoard() = uiTest {
        session.importBoard(file, board(rev))
        assertEquals(FileRequest.OpenAt(file, rev), session.importedFrom()?.openSource())
        val opened = mutableListOf<String>()
        val inspecting = mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalOpenFile provides { path -> opened += path }) {
                DittoTheme { if (inspecting.value) InspectorContent(session) else ElementsContent(session) }
            }
        }
        val row = hasAnyAncestor(hasTestTag(ASSEMBLY_ROW))
        onNode(hasTestTag(IMPORT_MARK) and row, useUnmergedTree = true).performClick()
        inspecting.value = true
        waitForIdle()
        onNodeWithTag(IMPORT_MARK).performClick()
        waitForIdle()
        assertEquals(listOf(file, file), opened)
    }

    @Test
    fun reimportLeavesTheMissingBoardInPlaceUntilAnotherIsChosen() = uiTest {
        val choices = listOf(BoardChoice(other, "Rev A"))
        session.importBoard(file, board(rev), choices + BoardChoice(rev, "Rev B"))
        val requests = assertNotNull(Workspace(session, documentFiles = files).files)
        val before = session.document
        val assembly = before.assemblies.single().id
        saved = BoardSnapshot(emptyList(), absent, choices)
        setContent {
            CompositionLocalProvider(LocalPartFiles provides requests) {
                DittoTheme { InspectorContent(session) }
            }
        }
        coroutineScope {
            val serving = launch { requests.serve() }
            try {
                onNode(namedAction(MAKE_INDEPENDENT_TITLE)).assertIsEnabled()
                onNode(namedAction("Reimport")).performClick()
                snapshotFlow { file in session.absentBoards || file in requests.unreadable }.first { it }
                assertSame(before, session.document)
                assertEquals(1, reads)
                saved = BoardSnapshot(listOf(board(other)), choices = choices)
                onNodeWithTag("$SELECT_FIELD:Board").performClick()
                waitForIdle()
                onNodeWithText("Rev A").performClick()
                snapshotFlow { session.document !== before || requests.failure != null }.first { it }
            } finally {
                serving.cancel()
            }
        }
        assertEquals(2, reads)
        assertEquals(other, session.document.boardAnchor(assembly)?.from?.board)
        session.undo()
        assertEquals(before, session.document)
    }

    @Test
    fun aMissingFileOffersBothWaysOutOnTheAssembly() = uiTest {
        session.importBoard(file, board(rev))
        val before = session.document
        val requests = assertNotNull(Workspace(session, documentFiles = files).files)
        requests.perform(FileRequest.RefreshImports(session))
        assertSame(before, session.document)
        assertEquals("Demoboard", boardProjectTitle("D:\\projects\\Demoboard\\project.dittotrace"))
        setContent {
            CompositionLocalProvider(LocalPartFiles provides requests) {
                DittoTheme { InspectorContent(session) }
            }
        }
        onNode(hasText("$IMPORT_NOT_REFRESHED Demoboard"), useUnmergedTree = true).assertExists()
        onNode(namedAction(FIND_FILE)).assertIsEnabled()
        onNode(namedAction(MAKE_INDEPENDENT_TITLE)).performClick()
        waitForIdle()
        assertTrue(session.document.importedFiles.isEmpty())
        session.undo()
        assertEquals(before, session.document)
    }

    @Test
    fun findingAnotherFileRequiresTheLinkedBoardBeforeRelinking() = runBlocking {
        session.importBoard(file, board(rev))
        val before = session.document
        val requests = assertNotNull(Workspace(session, documentFiles = files).files)
        requests.perform(FileRequest.RefreshImports(session))
        val selected = mutableListOf<FileRequest>()
        val anchor = assertNotNull(before.boardAnchor(before.assemblies.single().id))
        val failure = assertNotNull(session.importFailureOf(anchor, requests.unreadable, selected::add))
        assertNull(failure.why)
        assertEquals(Language.spoken.findTheFileWhereItIs("Demoboard"), failure.hint)
        failure.fixes.first().apply()
        assertEquals(FileRequest.FindImport(session, file), selected.single())
        val moved = "moved/$file"
        val find = FileRequest.FindImport(session, file, moved)
        saved = BoardSnapshot(emptyList(), absent)
        requests.perform(find)
        assertSame(before, session.document)
        assertTrue(file in requests.unreadable)
        saved = BoardSnapshot(listOf(board(rev, "2 mm")))
        requests.perform(find)
        assertTrue(requests.unreadable.isEmpty())
        assertEquals(listOf(moved), session.document.importedFiles)
        assertNull(session.importFailureOf(session.document.part(anchor.id), requests.unreadable) {})
    }

    @Test
    fun aRemovedBoardKeepsItsShapeWhileItsSiblingRefreshes() = runBlocking {
        session.importBoard(file, board(other))
        session.importBoard(file, board(rev))
        val requests = assertNotNull(Workspace(session, documentFiles = files).files)
        val before = session.document
        val anchor = assertNotNull(before.boardAnchor(before.assemblies.last().id))
        val plug = before.parts.single { it.assembly == anchor.assembly && it.id != anchor.id }
        val sibling = assertNotNull(before.boardAnchor(before.assemblies.first().id))
        saved = BoardSnapshot(listOf(board(other, "2 mm")), absent)
        requests.perform(FileRequest.RefreshImports(session))
        assertEquals(1, reads)
        assertTrue(requests.unreadable.isEmpty())
        assertEquals(anchor, session.document.part(anchor.id))
        assertEquals(plug, session.document.part(plug.id))
        val updated = session.document.part(sibling.id)
        assertTrue(updated.features != sibling.features)
        assertNull(session.importFailureOf(updated, requests.unreadable) {})
        val failure = assertNotNull(session.importFailureOf(plug, requests.unreadable) {})
        assertEquals("Rev B is no longer in Demoboard", failure.what)
        assertEquals("Pick another board, or make Demoboard independent to keep it as it is", failure.hint)
        val fix = failure.fixes.single()
        assertEquals(MAKE_INDEPENDENT_TITLE, fix.label)
        fix.apply()
        assertEquals(listOf(other), session.document.linkedBoards(file))
        assertNull(session.document.part(plug.id).from)
        session.undo()
        saved = BoardSnapshot(session.document.linkedBoards(file).map { board(it) })
        requests.perform(FileRequest.RefreshImports(session))
        assertNull(session.importFailureOf(session.document.part(anchor.id), requests.unreadable) {})
    }

    @Test
    fun aMissingBoardIsReadOnceNoMatterHowManyUnrelatedPartsThereAre() = runBlocking {
        saved = BoardSnapshot(emptyList(), absent)
        for (size in listOf(10, 1_000)) {
            val parts = List(size) { Part(PartId("other$it")) }
            val current = Session(Document(parts = parts), "Case")
            current.importBoard(file, board(rev))
            val before = current.document
            val requests = assertNotNull(Workspace(current, documentFiles = files).files)
            reads = 0
            requests.perform(FileRequest.RefreshImports(current))
            assertEquals(1, reads)
            assertSame(before, current.document)
            val anchor = assertNotNull(before.boardAnchor(before.assemblies.single().id))
            assertNotNull(current.importFailureOf(anchor, requests.unreadable) {})
        }
    }
}
