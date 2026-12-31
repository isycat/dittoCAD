package dittocad.ui

import androidx.compose.runtime.snapshots.Snapshot
import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.DocumentRecovery
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.HostRecovery
import com.isycat.editormodule.host.Runs
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.model.document.ProjectFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Unsaved work in a project, kept against a crash, offered back by the next start and given to one window alone. */
class ProjectRecoveryTest {
    private val home: Path = Files.createTempDirectory("project-recovery")
    private val copies = home.resolve("kept")
    private val running = mutableSetOf<String>()

    @AfterTest
    fun removeFiles() {
        home.toFile().deleteRecursively()
    }

    private fun storeFor(directory: Path, name: String) = HostRecovery(
        directory.filePath,
        runs = object : Runs {
            override val own = name
            override val started: String? = null

            override suspend fun running(name: String, started: String?) = name in running
        },
    )

    /** A window of the program, its run named [name], running until it is [killed]; its files read on [reading]. */
    private inner class Window(
        private val name: String,
        shown: CoroutineDispatcher = Dispatchers.Unconfined,
        reading: CoroutineDispatcher = Dispatchers.Unconfined,
        files: PlacedFiles = DesktopFiles(),
        fileRecovery: DocumentRecovery? = null,
    ) {
        val workspace = Workspace(documentFiles = files)
        private val job = SupervisorJob()
        val documents = HostDocuments(
            "dittoCAD",
            HostExtensions.of(listOf(DittoCadModule(workspace))),
            Log(),
            NoDialogs,
            CoroutineScope(shown + job),
            platform = DesktopHost(reading),
            recovery = fileRecovery,
        )
        private val store = storeFor(copies, name)

        /** Ends once a copy is first deleted. */
        val deleted = CompletableDeferred<Unit>()

        val recovery = ProjectRecovery(
            documents,
            object : DocumentRecovery by store {
                override suspend fun delete(files: List<FilePath>) {
                    store.delete(files)
                    deleted.complete(Unit)
                }
            },
        )

        init {
            running += name
        }

        fun killed() {
            running -= name
        }

        /** What the window was asked for ends. */
        suspend fun ended() {
            val shared = documents.documentContext.scope.coroutineContext.job
            generateSequence { (job.children.filter { it !== shared } + shared.children).filter { it.isActive }.toList().ifEmpty { null } }
                .forEach { it.joinAll() }
        }

        suspend fun opened(place: Path): HostedDocument {
            documents.open(place.filePath)
            ended()
            return assertIs<HostedDocument>(documents.front, "opened: ${documents.problem}")
        }

        suspend fun openLeft() {
            recovery.offerLeft()
            documents.openLeftUnsaved()
            ended()
        }

        suspend fun save(document: HostedDocument) {
            documents.save(document)
            ended()
        }
    }

    private object NoDialogs : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null

        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }

    private fun project(name: String): Path = runBlocking {
        val root = Files.createDirectory(home.resolve(name)).resolve(ProjectFiles.ROOT)
        DesktopFiles().writeProject(root.toString(), ProjectFiles.write(Document.of(Part(name = "Lid"))))
        root
    }

    private fun held(root: Path) = root.parent.toFile().walkTopDown().filter { it.isFile }.associate { it.path to it.readText() }

    private fun partsIn(root: Path) = runBlocking { ProjectFiles.read(DesktopFiles().readProject(root.toString())).parts.map { it.name } }

    private fun HostedDocument.adding(part: String) = session.changeDocument(session.document.addingPart(part).first)

    private val HostedDocument.parts get() = session.document.parts.map { it.name }

    private fun kept(directory: Path = copies): List<Path> = directory.toFile().walkTopDown().filter {
        it.isFile && it.extension == PART_EXTENSION
    }.map { it.toPath() }.toList()

    private class ProjectPicker(private val disk: PlacedFiles = DesktopFiles()) : PlacedFiles by disk {
        var choice: ProjectChoice? = null
        var full = false
        var whileWriting: () -> Unit = {}

        override suspend fun chooseProject(title: String, name: String): ProjectChoice? = choice

        override suspend fun writeProject(place: String, files: Map<String, String>, gone: Set<String>?, git: ProjectGitSetup?) {
            if (full) throw FileFailure("The disk is full")
            whileWriting()
            disk.writeProject(place, files, gone, git)
        }
    }

    @Test
    fun onlyACompletedProjectSaveRetiresTheUntitledCopy() = runBlocking {
        listOf(10, 1_000).forEach { tabs ->
            val directory = home.resolve("documents-$tabs")
            val before = storeFor(directory, "first")
            val crashed = Window("first", fileRecovery = before)
            crashed.documents.new(crashed.documents.extensions.files.single())
            crashed.ended()
            assertIs<HostedDocument>(crashed.documents.front).adding("Pin")
            assertTrue(crashed.documents.keepForSystemEnd())
            crashed.killed()

            val picker = ProjectPicker()
            val forgotten = mutableListOf<EditorDocument>()
            val current = storeFor(directory, "next")
            val recovery = object : DocumentRecovery by current {
                override fun forget(document: EditorDocument): List<FilePath> {
                    forgotten += document
                    return current.forget(document)
                }
            }
            val next = Window("next", files = picker, fileRecovery = recovery)
            next.ended()
            next.documents.openLeftUnsaved()
            next.ended()
            val opened = assertIs<HostedDocument>(next.documents.front)
            assertTrue(opened.untitled)
            val files = checkNotNull(next.workspace.files)
            val link = HostLink(next.workspace, files, next.documents.documentContext)
            next.workspace.host = link
            repeat(tabs) { link.tabOf(HostedReading(next.workspace, Tab.Reading("file-$it"), directory.resolve("$it").filePath)) }
            link.tabOf(opened)
            val copy = kept(directory).single()
            val save = FileRequest.Save(opened.session, ask = true, asProject = true)
            files.perform(save)
            assertEquals(copy, kept(directory).single(), "cancelled")
            val root = Files.createDirectory(home.resolve("hinge-$tabs")).resolve(ProjectFiles.ROOT)
            picker.choice = ProjectChoice(root.toString())
            picker.full = true
            files.perform(save)
            assertEquals(copy, kept(directory).single(), "failed")
            assertTrue(forgotten.isEmpty())
            assertTrue(next.documents.unsaved(opened))
            picker.full = false
            files.perform(save)
            next.ended()
            assertEquals(opened.parts, partsIn(root))
            assertFalse(next.documents.unsaved(opened))
            assertEquals(listOf<EditorDocument>(opened), forgotten)
            assertTrue(kept(directory).isEmpty(), "gone before the next autosave")
            next.killed()
        }
    }

    @Test
    fun anEditDuringProjectSaveStaysUnsaved() = runBlocking {
        val root = Files.createDirectory(home.resolve("hinge")).resolve(ProjectFiles.ROOT)
        val picker = ProjectPicker().also { it.choice = ProjectChoice(root.toString()) }
        val window = Window("1", files = picker)
        window.documents.new(window.documents.extensions.files.single())
        window.ended()
        val opened = assertIs<HostedDocument>(window.documents.front)
        val files = checkNotNull(window.workspace.files)
        val link = HostLink(window.workspace, files, window.documents.documentContext)
        window.workspace.host = link
        link.tabOf(opened)
        opened.adding("Pin")
        val written = opened.parts
        picker.whileWriting = { opened.adding("Leaf") }
        files.perform(FileRequest.Save(opened.session, ask = true, asProject = true))
        assertEquals(written, partsIn(root))
        assertTrue(window.documents.unsaved(opened))
        window.recovery.keep()
        assertTrue("Leaf" in kept().single().toFile().readText())
    }

    @Test
    fun anEditedProjectIsCopiedAndItsOwnFilesStayAsTheyWere() = runBlocking {
        val root = project("hinge")
        val before = held(root)
        val window = Window("1")
        val opened = window.opened(root)
        window.recovery.keep()
        assertEquals(emptyList(), kept(), "nothing unsaved, nothing kept")
        opened.adding("Pin")
        window.recovery.keep()
        val copy = kept().single()
        val written = Files.getLastModifiedTime(copy)
        assertEquals(before, held(root), "the project is untouched")
        // The same work is not written again.
        copy.writeText("as it stands")
        window.recovery.keep()
        assertEquals("as it stands", copy.toFile().readText(), "written at $written, unchanged since")
        opened.adding("Leaf")
        window.recovery.keep()
        assertTrue("Leaf" in copy.toFile().readText(), "changed, so written again")
    }

    @Test
    fun workAKilledRunLeftOpensAgainUnsavedAndSavesToItsProject() = runBlocking {
        val hinge = project("hinge")
        val clamp = project("clamp")
        val crashed = Window("1")
        crashed.opened(hinge).adding("Pin")
        crashed.opened(clamp).adding("Jaw")
        crashed.recovery.keep()
        crashed.killed()

        val next = Window("2")
        next.recovery.offerLeft()
        assertEquals(setOf("hinge", "clamp"), next.documents.leftTitles.toSet())
        next.documents.openLeftUnsaved()
        next.ended()
        val back = next.documents.documents.filterIsInstance<HostedDocument>().associateBy { it.title }
        assertEquals(setOf("hinge", "clamp"), back.keys, "both opened: ${next.documents.problem}")
        val opened = back.getValue("hinge")
        assertEquals(listOf("Lid", "Pin"), opened.parts)
        assertTrue(opened.dirty)
        assertEquals(2, kept().size, "kept again as the new run's own, what they were opened from gone")
        next.save(opened)
        assertFalse(opened.dirty, "saved: ${next.documents.problem}")
        assertEquals(listOf("Lid", "Pin"), partsIn(hinge))
        assertEquals(listOf("Lid"), partsIn(clamp), "the other is as it was saved")
        back.getValue("clamp").session.undo()
        assertEquals(listOf("Lid"), back.getValue("clamp").parts, "one step back to the project as saved")
    }

    @Test
    fun aPieceOfAProjectIsOfferedBackAndSavesOnlyItself() = runBlocking {
        val root = project("hinge")
        val piece = root.parent.toFile().walkTopDown().single { it.name == ProjectFiles.PART }.toPath()
        val crashed = Window("1")
        val opened = crashed.opened(piece)
        opened.session.changeDocument(
            opened.session.document.updatingPart(opened.session.document.parts.single().id) {
                it.copy(name = "Steel lid")
            },
        )
        crashed.recovery.keep()
        crashed.killed()
        val next = Window("2")
        next.openLeft()
        val back = assertIs<HostedDocument>(next.documents.front, "opened: ${next.documents.problem}")
        assertEquals(piece.toString(), back.session.place)
        next.save(back)
        assertTrue("Steel lid" in piece.toFile().readText(), "saved: ${next.documents.problem}")
    }

    @Test
    fun savingClosingOrLettingGoRemovesTheCopy() = runBlocking {
        val window = Window("1")
        val saved = window.opened(project("saved")).also { it.adding("Pin") }
        val closed = window.opened(project("closed")).also { it.adding("Pin") }
        window.recovery.keep()
        assertEquals(2, kept().size)
        window.save(saved)
        window.recovery.keep()
        assertEquals(1, kept().size, "saved")
        window.documents.close(closed)
        window.documents.discardAsked()
        window.recovery.keep()
        assertEquals(0, kept().size, "let go as it closed")
        saved.adding("Leaf")
        window.recovery.keep()
        window.killed()
        val next = Window("2")
        next.recovery.offerLeft()
        next.documents.letLeftUnsavedGo()
        next.ended()
        assertEquals(0, kept().size, "let go as it was offered")
        assertEquals(emptyList(), next.documents.leftTitles)
    }

    @Test
    fun aSavedProjectsCopyGoesAtOnceWhileTheProgramRuns() = runBlocking {
        val window = Window("1")
        val opened = window.opened(project("hinge"))
        val runs = CoroutineScope(Dispatchers.Unconfined).launch { window.recovery.run() }
        opened.adding("Pin")
        Snapshot.sendApplyNotifications()
        window.recovery.keep()
        assertEquals(1, kept().size)
        window.save(opened)
        Snapshot.sendApplyNotifications()
        // Another test's window may hand the change on, on a thread of its own.
        window.deleted.await()
        assertEquals(0, kept().size, "gone as it is saved, not at the next interval")
        runs.cancel()
    }

    @Test
    fun quittingLeavesNothingToOffer() = runBlocking {
        val window = Window("1")
        window.opened(project("hinge")).adding("Pin")
        window.recovery.keep()
        window.recovery.close()
        window.killed()
        val next = Window("2")
        next.recovery.offerLeft()
        assertEquals(emptyList(), next.documents.leftTitles)
    }

    @Test
    fun twoWindowsNeverTakeTheSameWork() = runBlocking {
        val crashed = Window("1")
        crashed.opened(project("hinge")).adding("Pin")
        crashed.recovery.keep()
        val beside = Window("2")
        beside.recovery.offerLeft()
        assertEquals(emptyList(), beside.documents.leftTitles, "a window still running keeps its own work")
        crashed.killed()
        val third = Window("3")
        beside.recovery.offerLeft()
        third.recovery.offerLeft()
        beside.documents.openLeftUnsaved()
        beside.ended()
        third.documents.openLeftUnsaved()
        third.ended()
        assertEquals(1, beside.documents.documents.size, "the first to ask has it")
        assertEquals(0, third.documents.documents.size)
        val fourth = Window("4")
        fourth.recovery.offerLeft()
        assertEquals(emptyList(), fourth.documents.leftTitles, "nor is it offered while the window that took it runs")
    }

    @Test
    fun workOfAProjectOpenAlreadyComesBackInItsTab() = runBlocking {
        val root = project("hinge")
        val crashed = Window("1")
        crashed.opened(root).adding("Pin")
        crashed.recovery.keep()
        crashed.killed()
        val next = Window("2")
        val opened = next.opened(root)
        next.openLeft()
        assertEquals(1, next.documents.documents.size, "never two tabs saving over each other")
        assertEquals(listOf("Lid", "Pin"), opened.parts)
        opened.session.undo()
        assertEquals(listOf("Lid"), opened.parts)
    }

    @Test
    fun workTwoRunsLeftOfAProjectOpensInOneTab() = runBlocking {
        val root = project("hinge")
        for (name in listOf("1", "2")) {
            val crashed = Window(name)
            crashed.opened(root).adding("Pin")
            crashed.recovery.keep()
            crashed.killed()
        }
        // Read beside the interface's thread, as the app reads them: both are under way at once.
        val next = Window("3", shown = Dispatchers.Default.limitedParallelism(1), reading = Dispatchers.IO)
        next.openLeft()
        val back = assertIs<HostedDocument>(next.documents.documents.single(), "never two tabs saving over each other")
        assertEquals(listOf("Lid", "Pin"), back.parts)
        back.session.undo()
        assertEquals(listOf("Lid"), back.parts, "the same work twice is one step")
    }

    @Test
    fun workThatDoesNotOpenIsKeptAndSaidWhere() = runBlocking {
        val root = project("hinge")
        val crashed = Window("1")
        crashed.opened(root).adding("Pin")
        crashed.recovery.keep()
        kept().single().writeText("not a document")
        crashed.killed()
        val next = Window("2")
        next.openLeft()
        assertEquals(emptyList(), next.documents.documents.toList())
        val aside = kept().single()
        assertTrue(aside.toString() in next.documents.problem.orEmpty(), next.documents.problem)
        assertEquals("not a document", aside.toFile().readText())
    }
}
