package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import dittocad.model.exchange.MeshDetail
import dittocad.model.exchange.MeshFile
import dittocad.model.exchange.MeshForm
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Send to slicer: the parts or assemblies picked, or the whole document, meshed as the mesh export settings say and
 * opened in the slicer chosen in Settings, started by a program and its arguments or by an address (owner, 2026-11-19).
 */
@OptIn(ExperimentalTestApi::class)
class SlicersTest {
    /** A system that keeps what it was asked to start, its programs found where [found] says. */
    private class Launcher(val found: Set<String> = emptySet(), val held: CompletableDeferred<Unit>? = null) : SlicerLauncher {
        val sent = mutableListOf<Triple<MeshFile, MeshForm, Slicer>>()

        override val builtIns = listOf(Slicer("Bambu Studio", "bambu-studio \"\$file\""), Slicer("PrusaSlicer", "prusa-slicer"))

        override fun found(template: String): Boolean? = SlicerLaunch.programOf(template)?.let { it in found }

        override suspend fun send(file: MeshFile, form: MeshForm, slicer: Slicer) {
            sent += Triple(file, form, slicer)
            held?.await()
        }
    }

    private val file = SentFile("C:\\prints\\lid.3mf", "file:/C:/prints/lid.3mf")

    @Test
    fun aProgramTemplateRunsItsProgramWithTheFileWhereItSays() {
        assertEquals(
            SlicerLaunch.Program(listOf("C:\\Program Files\\Bambu Studio\\bambu-studio.exe", "--slice", "C:\\prints\\lid.3mf")),
            SlicerLaunch.of("\"C:\\Program Files\\Bambu Studio\\bambu-studio.exe\" --slice \"\$file\"", file),
        )
        assertEquals(
            SlicerLaunch.Program(listOf("prusa-slicer", "C:\\prints\\lid.3mf")),
            SlicerLaunch.of("prusa-slicer", file),
            "added at its end",
        )
    }

    @Test
    fun anAddressTemplateIsOpenedByTheSystemWithTheFilesAddress() {
        assertEquals(SlicerLaunch.Address("potato://file:/C:/prints/lid.3mf"), SlicerLaunch.of("potato://\$uri", file))
        assertEquals(SlicerLaunch.Address("slicer://open?file=file:/C:/prints/lid.3mf"), SlicerLaunch.of("slicer://open?file=", file))
        assertNull(SlicerLaunch.programOf("potato://\$uri"), "an address runs no program of ours")
    }

    @Test
    fun theListStartsBuiltInIsKeptAsChangedAndPutBack() {
        val preferences = RunPreferences()
        val launcher = Launcher(found = setOf("prusa-slicer"))
        val slicers = Slicers(preferences, launcher)
        assertEquals(launcher.builtIns, slicers.entries)
        assertEquals("PrusaSlicer", slicers.chosen?.name, "the first found on this computer, nothing chosen yet")
        slicers.add()
        slicers.edit(2, Slicer("Potato", "potato://\$uri", MeshForm.STL))
        slicers.choose(slicers.entries[2])
        slicers.remove(0)
        val next = Slicers(preferences, launcher)
        assertEquals(listOf("PrusaSlicer", "Potato"), next.entries.map { it.name }, "kept for the next start")
        assertEquals(Slicer("Potato", "potato://\$uri", MeshForm.STL), next.chosen)
        next.edit(1, Slicer("Potato 2", "potato://\$uri", MeshForm.STL))
        assertEquals("Potato 2", next.chosen?.name, "the one chosen stays chosen renamed")
        next.reset()
        assertEquals(launcher.builtIns, Slicers(preferences, launcher).entries)
    }

    @Test
    fun meshSettingsAreKeptForTheNextStart() {
        val preferences = RunPreferences()
        MeshExporting(preferences).let { it.change(it.settings.copy(detail = MeshDetail.CUSTOM, longestSide = "2 mm")) }
        val kept = MeshExporting(preferences).settings
        assertEquals(MeshDetail.CUSTOM, kept.detail)
        assertEquals("2 mm", kept.longestSide)
    }

    @Test
    fun aPartPickedIsSentAloneAndNothingPickedSendsTheDocument() = uiTest {
        val launcher = Launcher()
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session, documentFiles = NoFiles, slicerLauncher = launcher)
        setContent { DittoScreen(workspace) }
        session.addPart()
        session.view.enterPart(null)
        val part = session.document.parts.first()
        session.view.select(Selection.Part(part.id))
        val send = workspace.commands.single { it.id == Commands.SEND_TO_SLICER }
        assertTrue(send.inMenu(workspace), "in the right-click menu of a part")
        assertFalse(send.onBar(workspace), "not on the bar")
        assertTrue(workspace.runCommand(Commands.SEND_TO_SLICER))
        settleUntil("the mesh sent to the slicer") { launcher.sent.size == 1 }
        val (mesh, form, slicer) = launcher.sent.single()
        assertEquals(part.name, mesh.name)
        assertEquals(MeshForm.THREE_MF, form)
        assertEquals("Bambu Studio", slicer.name)
        session.view.select(Selection.Empty)
        assertTrue(workspace.runCommand(Commands.SEND_TO_SLICER))
        settleUntil("the second mesh sent") { launcher.sent.size == 2 }
        assertEquals(SampleModel.TITLE, launcher.sent.last().first.name, "the whole document")
    }

    /** Print says what it meshes, and for which slicer, from the moment it is asked until it is sent; asked again, it is once. */
    @Test
    fun printSaysItIsMeshingUntilItIsSent() = uiTest {
        val held = CompletableDeferred<Unit>()
        val launcher = Launcher(held = held)
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session, documentFiles = NoFiles, slicerLauncher = launcher)
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(Commands.SEND_TO_SLICER))
        settleUntil("meshing said") { workspace.files?.meshing != null }
        onNode(hasTestTag(OPENING_BAR)).assertExists()
        onNode(hasText("Meshing for Bambu Studio")).assertExists()
        settleUntil("the mesh sent to the slicer") { launcher.sent.size == 1 }
        workspace.runCommand(Commands.SEND_TO_SLICER)
        held.complete(Unit)
        settleUntil("meshing ended") { workspace.files?.meshing == null }
        waitForIdle()
        onNode(hasTestTag(OPENING_BAR)).assertDoesNotExist()
        assertEquals(1, launcher.sent.size, "asked again while meshing, sent once")
    }

    /** Evaluations at once, with work behind everything else held until the test runs it. */
    private class Held : Evaluations {
        val behind = ArrayDeque<() -> Unit>()

        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(ended(work))

        override val hasBesides: Boolean get() = true

        override fun <T : Any> runBehind(work: () -> T, done: (T) -> Unit) {
            behind += { done(work()) }
        }

        fun runBehind() {
            while (behind.isNotEmpty()) behind.removeFirst()()
        }
    }

    /**
     * The volumes are meshed to print behind everything else as the model comes to rest: Print then meshes none and
     * evaluates nothing, and only writes the file (owner, 2026-12-02: Print took 3 s on the Wabeco).
     */
    @Test
    fun printFindsTheVolumesMeshedAhead() = uiTest {
        val held = Held()
        val launcher = Launcher()
        val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = held)
        val workspace = Workspace(session, documentFiles = NoFiles, slicerLauncher = launcher)
        setContent { DittoScreen(workspace) }
        session.addPart()
        val rests = session.rests
        held.runBehind()
        val ahead = session.printMeshes
        assertTrue(session.rests > rests, "come to rest once meshed ahead, what the meshing read let go")
        assertTrue(ahead.madeNow > 0 && ahead.byBody.isNotEmpty(), "meshed ahead")
        assertTrue(workspace.runCommand(Commands.SEND_TO_SLICER))
        settleUntil("the mesh sent to the slicer") { launcher.sent.size == 1 }
        waitForIdle()
        assertEquals(0, session.printMeshes.madeNow, "Print meshed none")
        assertEquals(ahead.byBody.keys, session.printMeshes.byBody.keys)
    }

    /**
     * Meshed ahead with a shelf, the volumes wait on it, none held in the app's memory, and Print still meshes none: it
     * reads them back from the shelf (owner, 2026-12-03: Print instant, its meshes out of memory at rest).
     */
    @Test
    fun printFindsTheVolumesMeshedAheadOnTheShelf() = uiTest {
        val root = java.nio.file.Files.createTempDirectory("shelf")
        val shelf = FileShelf(root)
        PrintShelf.installed = shelf
        try {
            val held = Held()
            val launcher = Launcher()
            val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = held)
            val workspace = Workspace(session, documentFiles = NoFiles, slicerLauncher = launcher)
            setContent { DittoScreen(workspace) }
            session.addPart()
            held.runBehind()
            val ahead = session.printMeshes
            assertTrue(ahead.byBody.isNotEmpty() && !ahead.held, "meshed ahead, each on the shelf")
            assertEquals(ahead.byBody.size, shelf.files.size, "a file for each")
            assertTrue(workspace.runCommand(Commands.SEND_TO_SLICER))
            settleUntil("the mesh sent to the slicer") { launcher.sent.size == 1 }
            waitForIdle()
            assertEquals(0, session.printMeshes.madeNow, "Print meshed none")
            assertTrue(launcher.sent.single().first.bytes.isNotEmpty(), "and wrote the file")
        } finally {
            PrintShelf.installed = null
            shelf.close()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun exportMeshOfPartsPickedOffersTheMeshFormsAlone() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session, documentFiles = NoFiles)
        setContent { DittoScreen(workspace) }
        session.addPart()
        session.view.enterPart(null)
        session.view.select(Selection.Rows(session.document.parts.map { Selection.Part(it.id) }))
        assertTrue(workspace.runCommand(Commands.EXPORT_MESH))
        waitForIdle()
        assertEquals(session.document.parts.map { it.id }.toSet(), workspace.exporting?.parts)
        ExportForm.MESHES.forEach { onNode(hasTestTag(EXPORT_FORM + it.name)).assertExists() }
        onNode(hasTestTag(EXPORT_FORM + ExportForm.STEP.name)).assertDoesNotExist()
        onNode(hasTestTag(EXPORT_MESH_SETTINGS)).assertExists()
    }

    /** Files that write nothing anywhere. */
    private object NoFiles : DocumentFiles {
        override suspend fun pick(): OpenedFile? = null

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm) =
            SavedFile(name, "$name.${form.extension}")
    }
}
