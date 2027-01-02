package dittocad.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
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
