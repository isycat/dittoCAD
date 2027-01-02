package dittocad.desktop

import androidx.compose.runtime.snapshots.Snapshot
import com.isycat.editormodule.Log
import com.isycat.editormodule.frame.EditorRun
import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.DocumentRecovery
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.HostRecovery
import com.isycat.editormodule.host.Runs
import com.isycat.editormodule.host.SessionHome
import dittocad.model.document.BoardLink
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import dittocad.ui.DesktopFiles
import dittocad.ui.DittoCadModule
import dittocad.ui.DocumentType
import dittocad.ui.FileRequest
import dittocad.ui.HostedDocument
import dittocad.ui.Workspace
import dittotrace.app.DesignDocument
import dittotrace.app.DesignType
import dittotrace.app.TraceModule
import dittotrace.project.Project
import dittotrace.project.ProjectHead
import dittotrace.project.withNewBoard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DesignTabsTest {
    private val folder = Files.createTempDirectory("design-tabs")
    private val files = DesktopFiles()
    private val windowScope = CoroutineScope(Dispatchers.Unconfined)
    private var window: HostDocuments? = null
    private val workspace = Workspace(documentFiles = ThumbnailCachingFiles(files), sharedDocuments = { window })

    @AfterTest
    fun removeFiles() {
        windowScope.cancel()
        folder.toFile().deleteRecursively()
    }

    private fun host(copies: DocumentRecovery? = null) = HostDocuments(
        "dittoCAD",
        HostExtensions.of(listOf(DittoCadModule(workspace, sharedGeneral = true), TraceModule())),
        Log(),
        files.dialog,
        windowScope,
        recovery = copies,
        platform = DesktopHost(Dispatchers.Unconfined),
    ).also { window = it }

    private suspend fun HostDocuments.finishOpening() {
        val shared = documentContext.scope.coroutineContext.job
        windowScope.coroutineContext.job.children.filter { it !== shared }.toList().joinAll()
        assertNull(problem)
    }

    @Test
    fun theBlinkingLightSchematicAndItsNineComponentsShareOneProject() = runBlocking {
        val sample = Path.of(checkNotNull(System.getProperty("dittocad.traceSample")))
        val documents = host()
        documents.open(sample.resolve(ProjectHead.FILE).filePath)
        documents.finishOpening()
        val project = assertIs<DesignDocument>(documents.front).project
        assertNotNull(project.loadSchematic())
        val source = TraceBoards.read(project.toFile(), emptyList()).single()
        val names = source.components.keys.map { source.document.part(it).name }
        assertEquals(listOf("C1", "C2", "C3", "D1", "J1", "R1", "R2", "R3", "U1"), names.sorted())
        assertEquals(9, source.components.values.toSet().size)
        val head = sample.resolve(ProjectHead.FILE)
        val linked = TraceLinks().readAt(head.toString(), Files.readAllBytes(head), emptyList()).single()
        assertEquals(source.board, linked.board)
        assertEquals(source.components.values.toSet(), linked.components.values.toSet())
    }

    @Test
    fun anImportedBoardOpensByFileAndAnotherInTheSameProjectUsesItsTab() = runBlocking {
        val project = Project.empty("Supply").withNewBoard("Control").withNewBoard("Power")
        val file = Files.write(folder.resolve("supply.dittotrace"), project.toFile())
        val documents = host()
        val requests = assertNotNull(workspace.files)
        val (first, second) = project.head.boards
        val opening = launch(start = CoroutineStart.UNDISPATCHED) {
            requests.perform(FileRequest.OpenAt(file.toString(), BoardLink(second.file)))
        }
        documents.finishOpening()
        Snapshot.sendApplyNotifications()
        opening.join()
        val design = assertIs<DesignDocument>(documents.front)
        assertEquals(second.file, design.board?.file)
        requests.perform(FileRequest.OpenAt(file.toString(), BoardLink(first.file)))
        assertSame(design, documents.front)
        assertEquals(first.file, design.board?.file)
        assertEquals(1, documents.documents.size)
        requests.perform(FileRequest.OpenAt(file.toString(), BoardLink("boards/gone.dittotrace")))
        assertNotNull(documents.problem)
        assertEquals(first.file, design.board?.file)
        assertFalse(design.dirty)
    }

    @Test
    fun aDesignNamedWithAPartOpensBesideItAndADropShowsThatSameTab() = runBlocking {
        val part = folder.resolve("mount.dittocad")
        part.writeText(DocumentFormat.encode(Document.of(Part(name = "Mount"))))
        val file = Files.write(folder.resolve("power supply.dittotrace"), Project.empty("Supply").toFile())
        val args = arrayOf(part.toString(), file.toString())
        val run = checkNotNull(EditorRun.of(Launch.of(args).hostedFiles().toTypedArray()))
        assertEquals(listOf(part, file), run.files)
        assertTrue(Launch.of(arrayOf(part.toString())).hostedFiles().isEmpty())
        val documents = host()
        val opening = launch(start = CoroutineStart.UNDISPATCHED) { documents.openAtLaunch(run.files) }
        documents.finishOpening()
        Snapshot.sendApplyNotifications()
        opening.join()
        documents.finishOpening()
        val design = assertIs<DesignDocument>(documents.front)
        assertEquals("Supply", design.project.head.name)
        val mount = assertIs<HostedDocument>(documents.documents.first())
        documents.show(mount)
        assertTrue(documents.dropped(listOf(file.filePath)))
        documents.finishOpening()
        assertSame(design, documents.front)
        assertEquals(2, documents.documents.size)
        assertSame(mount.session, workspace.documents.single())
    }

    @Test
    fun aRelaunchRestoringThePartStillOffersTheDesignFromThatRun() = runBlocking {
        val store = folder.resolve("files")
        val old = HostRecovery(store.filePath)
        val run = Files.createDirectories(store.resolve(old.own.name))
        val part = run.resolve("1.dittocad")
        part.writeText(DocumentFormat.encode(Document.of(Part(name = "Mount"))))
        old.noted(part.filePath, null, "Mount", DocumentType.ID)
        val design = Files.write(run.resolve("2.dittotrace"), Project.empty("Supply").toFile())
        old.noted(design.filePath, null, "Supply", DesignType.id)
        val ending = object : Runs {
            override val own = "next"
            override val started: String? = null

            override suspend fun running(name: String, started: String?) = name == old.own.name
        }
        val next = HostRecovery(store.filePath, runs = ending)
        assertTrue(next.claimRestored(old.own.name).isEmpty())
        val offered = SessionHome(null, next, null).afterRestoring(old.own.name)
        val documents = host(offered.recovery)
        documents.finishOpening()
        assertEquals("Supply", documents.leftUnsaved.single().title)
        documents.openLeftUnsaved()
        documents.finishOpening()
        val recovered = assertIs<DesignDocument>(documents.front)
        assertTrue(recovered.untitled)
        assertEquals("Supply", recovered.project.head.name)
    }
}
