package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import dittocad.model.document.BoardSource
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.middleOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class BoardLinkTest {
    private val marker = Part().adding("Mark", ConstructionFeature(Datum.Point()))
    private val board = Part(name = "Board")
    private val socket = ExtrudeFeature(ProfileDefinition.Rectangle("4 mm", "2 mm"), "3 mm")
    private val plug = Part(PartId("P2"), "Plug").adding("Socket", socket).first
    private val source = BoardSource("control", null, Document(parts = listOf(board, plug), nextPart = 3), board.id, mapOf(plug.id to "J1"))
    private val bare = BoardSource(source.board, null, Document.of(board), board.id, emptyMap())
    private val files = object : PlacedFiles by DesktopFiles() {
        override val boards = BoardReader { _, _ -> listOf(bare) }

        override suspend fun read(place: String) = OpenedFile.of(place, byteArrayOf(), place)
    }

    private suspend fun linked(others: Int = 0): Pair<Session, SnapLink> {
        val parts = listOf(marker.first) + List(others) { Part(PartId("other$it")) }
        val session = Session(Document(parts = parts), "Case")
        session.importBoard("controller.dittotrace", source)
        session.view.enterPart(marker.first.id)
        val target = session.document.parts.single { it.from?.board?.component == "J1" }.id
        val solids = session.resultOf(target).evaluation.solids
        val body = solids.keys.single()
        val top = solids.getValue(body).faces.single { it.normalAt(middleOf(it)).z == 1.0 }
        val anchor = assertNotNull(facePointAt(target, body, top, middleOf(top), solids))
        val link = SnapLink(SnappedHandle(session.active, HandleOwner.Feature(marker.second), HandleNames.LOCATION), anchor)
        session.changeDocument(session.document.linkingSnap(link))
        assertTrue(link in session.evaluation.links.held)
        return session to link
    }

    private suspend fun refresh(session: Session, link: SnapLink) {
        val workspace = Workspace(session, documentFiles = files)
        val requests = assertNotNull(workspace.files)
        requests.perform(FileRequest.RefreshImports(session))
        assertTrue(requests.unreadable.isEmpty())
        assertNull(workspace.notices.of(workspace.shown))
        assertNull(session.document.partsById[link.to.part])
        assertEquals(listOf(link), session.document.snapLinks)
        assertTrue(link !in session.evaluation.links.held)
    }

    @Test
    fun removingAComponentLeavesItsLinkForRepairOnTheDrivenRow() = uiTest {
        val (session, link) = linked()
        val row = hasAnyAncestor(hasTestTag(SNAP_LINK_ROW))
        val problem = row and hasText("Not holding: what it is tied to is not there now")
        setContent { DittoTheme { PanelsAlone { LinksSection(session, marker.second) } } }
        onNode(row and hasText("the top face of Socket"), useUnmergedTree = true).assertExists()
        refresh(session, link)
        onNode(row and hasText("a face not there now"), useUnmergedTree = true).assertExists()
        onNode(problem, useUnmergedTree = true).assertExists()
        session.undo()
        assertTrue(link in session.evaluation.links.held)
        onNode(problem, useUnmergedTree = true).assertDoesNotExist()
        session.redo()
        onNode(problem, useUnmergedTree = true).assertExists()
        onNode(row and namedAction(RELINK_TITLE)).assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(link, session.view.reaching?.again)
        session.leaveTool()
        onNode(row and namedAction(UNLINK_TITLE)).assertIsEnabled().performClick()
        waitForIdle()
        assertTrue(session.document.snapLinks.isEmpty())
    }

    @Test
    fun removingAComponentReevaluatesOnlyItsDependentRegardlessOfOtherParts() = runBlocking {
        suspend fun work(others: Int): Pair<Int, Int> {
            val (session, link) = linked(others)
            val evaluated = session.partsEvaluated
            val visited = session.partsGoneOver
            refresh(session, link)
            val reopened = Session(session.document, "Case")
            assertEquals(reopened.evaluation.links.held, session.evaluation.links.held)
            return (session.partsEvaluated - evaluated) to (session.partsGoneOver - visited)
        }
        val few = work(10)
        assertEquals(1, few.first)
        assertEquals(few, work(1_000))
    }
}
