package dittocad.desktop

import com.isycat.editormodule.host.HostRecovery
import com.isycat.editormodule.host.Runs
import com.isycat.editormodule.host.systemRuns
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectFiles
import dittocad.ui.DesktopFiles
import dittocad.ui.EngineThread
import dittocad.ui.EvaluateNow
import dittocad.ui.FilePreferences
import dittocad.ui.FileRequest
import dittocad.ui.Pickables
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.picked
import dittocad.ui.picks
import dittocad.viewport.Camera
import kotlinx.coroutines.runBlocking
import toolkit.files.filePath
import java.awt.EventQueue
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A failure that ends the window writes every document open and starts the app again on them: each reopens as it
 * was, unsaved where it had changes, still to save where it was saved, its view, picks, undo and redo as they were;
 * failing again within a minute writes them but starts nothing.
 */
class RecoveryTest {
    private val folder = Files.createTempDirectory("dittocad-recovery-test")

    private fun workspace(session: Session? = null) =
        Workspace(session, FilePreferences(folder.resolve("preferences.properties")), DesktopFiles(), EvaluateNow, null, null)

    /** The test's folder goes with it, passed or failed. */
    @AfterTest
    fun removeFolder() {
        folder.toFile().deleteRecursively()
    }

    @Test
    fun relaunchClaimsOnlyTheRestoredRunsFileAndProjectCopies() = runBlocking {
        val manifest = Recovery(folder).write(workspace(Session(Part(), "part", null)), IllegalStateException("window"))
        val restored = checkNotNull(Recovery.runOf(manifest))
        for (name in listOf("files", "projects")) {
            val store = folder.resolve(name)
            val own = HostRecovery(store.filePath).own.name
            val other = "$own-other"
            for (run in listOf(own, other)) {
                Files.createDirectories(store.resolve(run)).resolve("1.dittocad").writeText(run)
            }
            val ending = object : Runs {
                override val own = "next"
                override val started: String? = null

                override suspend fun running(name: String, started: String?) = name == restored
            }
            val next = HostRecovery(store.filePath, runs = ending)
            assertEquals(other, next.left().single().copy.parent?.name)
            val claimed = next.claimRestored(restored)
            assertEquals(1, claimed.size)
            assertEquals(other, next.left().single().copy.parent?.name)
            next.release(claimed)
            val later = HostRecovery(store.filePath, runs = Runs.ended("later"))
            assertTrue(later.claimRestored(restored).isEmpty())
            assertEquals(other, later.left().single().copy.parent?.name)
        }
    }

    @Test
    fun theDocumentsReopenAsTheyWereWithTheirUndoRedoViewAndPicks() {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        val session = Session(block, "block", "C:/models/block.dittocad")
        val opened = session.document
        val steps = (1..4).map { n ->
            session.change(session.part.adding("box $n", ExtrudeFeature(ProfileDefinition.Rectangle("$n mm", "5 mm"), "20 mm")).first)
            session.document
        }
        session.undo()
        session.undo()
        // An edge and a corner picked with a feature's row: kept by their volume and the faces they bound.
        val pickables = Pickables(session.view.shown)
        session.view.select(picked(edges = listOf(pickables.edges.first().key), vertices = listOf(pickables.vertices.keys.first())))
        // The view's one camera is the world's; the frame the model is drawn in turns only the camera it is drawn with.
        val camera = Camera(Vec3(1.0, 2.0, 3.0), 150.0, 0.5, 0.25)
        session.view.worldCamera = camera
        var started = 0
        val recovery = Recovery(folder) { 1_000L }
        assertTrue(recovery.recover(workspace(session), IllegalStateException("broken")) { started++ }, "started again")
        val manifest = folder.resolve("recovery.properties")
        assertEquals(systemRuns.own, Recovery.runOf(manifest), "the run whose copies are not offered as well")
        val reopened = workspace()
        Recovery.restore(reopened, folder.resolve("recovery.properties"), EvaluateNow)
        val again = reopened.documents.single()
        assertEquals(session.document, again.document, "as it was")
        assertEquals("C:/models/block.dittocad", again.place, "still to save where it was saved")
        assertTrue(again.dirty, "with its changes unsaved")
        fun named(selection: Selection) = selection.picks.let { picks ->
            picks.edges.map { it.body to it.faces } to picks.vertices.map { it.body to it.faces }
        }
        assertEquals(named(session.view.selection), named(again.view.selection), "the edge and corner picked")
        assertEquals(session.view.inPart to session.view.editing, again.view.inPart to again.view.editing, "where the user was")
        // Where it looks from: the rest is the view's own settings, applied to any camera it is given.
        val place = { seen: Camera -> listOf(seen.target, seen.distance, seen.yaw, seen.pitch, seen.turn) }
        assertEquals(place(camera), place(again.view.worldCamera), "its view as it was")
        assertEquals(place(session.view.camera), place(again.view.camera), "drawn as it was")
        assertEquals(session.undoSteps, again.undoSteps, "the same steps to undo")
        assertEquals(session.redoSteps, again.redoSteps, "the same steps to redo")
        again.redo()
        again.redo()
        assertEquals(steps.last(), again.document, "redo replays the two undone")
        repeat(steps.size) { again.undo() }
        assertEquals(opened, again.document, "undo walks back to the document opened")
        assertFalse(Recovery(folder) { 30_000L }.recover(workspace(session), IllegalStateException("again")) { started++ }, "not again")
        assertEquals(1, started, "started once")
    }

    @Test
    fun whateverEndedTheWindowIsRecoveredFrom() {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        val open = workspace(Session(block, "block", null))
        val manifest = folder.resolve("recovery.properties")
        // Thrown in an effect or a background scope: nothing of the composition is in its trace.
        val fault = IllegalStateException("broken")
        var started = 0
        assertFalse(Recovery(folder) { 1_000L }.recoverAfter(open, fault, ended = false) { started++ }, "the window is still open")
        assertFalse(Files.exists(manifest), "nothing written for it")
        assertTrue(Recovery(folder) { 1_000L }.recoverAfter(open, fault, ended = true) { started++ }, "it ended the window")
        assertTrue(Files.exists(manifest), "the documents written")
        assertEquals(1, started, "started once")
        val composing = IllegalStateException("broken").apply {
            stackTrace = arrayOf(StackTraceElement("androidx.compose.runtime.Recomposer", "performRecompose", null, 1))
        }
        val later = Recovery(folder) { 100_000L }
        assertTrue(later.recoverAfter(open, composing, ended = false) { started++ }, "the composition's always ends it")
    }

    /** A document that fails each time once it is worked out, long after the start, must not start the app over and over. */
    @Test
    fun aFailureThatKeepsComingBackStopsStartingTheApp() {
        val open = workspace(Session(Part(), "block", null))
        val started = (0..9).filter { time ->
            Recovery(folder) { time * 90_000L }.recover(open, IllegalStateException("broken")) {}
        }
        assertEquals(listOf(0, 1, 2), started, "three starts, then the work is only kept")
        assertTrue(Recovery(folder) { 7_200_000L }.recover(open, IllegalStateException("broken")) {}, "hours later it starts again")
    }

    /**
     * The window's thread may be what stands still as the window ends, and the engine may be at work: the documents are
     * written without either.
     */
    @Test
    fun theDocumentsAreWrittenWhileTheWindowsThreadAndTheEngineStandStill() {
        val held = CountDownLatch(1)
        val stands = CountDownLatch(2)
        val stand = Runnable {
            stands.countDown()
            held.await()
        }
        val engine = Executors.newSingleThreadExecutor()
        try {
            val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
            val session = Session(block, "block", null, EngineThread(engine = engine))
            val open = workspace(session)
            EventQueue.invokeLater(stand)
            engine.execute(stand)
            stands.await()
            session.change(session.part.adding("pin", ExtrudeFeature(ProfileDefinition.Rectangle("2 mm", "2 mm"), "30 mm")).first)
            var relaunched: Path? = null
            val written = CompletableFuture.supplyAsync {
                Recovery(folder).recoverAfter(open, IllegalStateException("ended"), ended = true) { relaunched = it }
            }
            assertTrue(written.get(), "written, and the app started on it")
            val reopened = workspace()
            Recovery.restore(reopened, checkNotNull(relaunched), EvaluateNow)
            assertEquals(session.document, reopened.documents.single().document)
        } finally {
            held.countDown()
            engine.shutdownNow()
        }
    }

    /** Written before the window goes, the documents are not written again after: the app starts on what was kept then. */
    @Test
    fun whatWasKeptBeforeTheWindowWentIsWhatTheAppStartsOn() {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        val session = Session(block, "block", null)
        val open = workspace(session)
        val recovery = Recovery(folder) { 1_000L }
        val kept = session.document
        val manifest = recovery.keep(open, IllegalStateException("broken"))
        session.changeDocument(session.document.addingPart("Pin").first)
        var relaunched: Path? = null
        assertTrue(recovery.recoverAfter(open, IllegalStateException("broken"), ended = true) { relaunched = it })
        assertEquals(manifest, relaunched)
        val reopened = workspace()
        Recovery.restore(reopened, manifest, EvaluateNow)
        assertEquals(kept, reopened.documents.single().document)
    }

    /** A recovery that never ends leaves no app running unseen: the next start offers the work kept as it was edited. */
    @Test
    fun aRecoveryThatHangsEndsTheApp() {
        val ended = CountDownLatch(1)
        HangGuard.start("the test's recovery", hungAfter = 1, end = ended::countDown)
        ended.await()
    }

    @Test
    fun aProjectReopensStillSavedAsItsProject() = runBlocking {
        val root = Files.createDirectory(folder.resolve("hinge")).resolve(ProjectFiles.ROOT)
        DesktopFiles().writeProject(root.toString(), ProjectFiles.write(Document.of(Part(name = "Lid"))))
        val failed = workspace()
        checkNotNull(failed.files).perform(FileRequest.OpenAt(root.toString()))
        val session = checkNotNull(failed.front)
        session.changeDocument(session.document.addingPart("Pin").first)
        Recovery(folder) { 1_000L }.recover(failed, IllegalStateException("broken")) { }
        val reopened = workspace()
        Recovery.restore(reopened, folder.resolve("recovery.properties"), EvaluateNow)
        val again = reopened.documents.single()
        assertTrue(again.dirty)
        checkNotNull(reopened.files).perform(FileRequest.Save(again, ask = false))
        assertFalse(again.dirty)
        val files = DesktopFiles().readProject(root.toString())
        assertEquals(listOf("Lid", "Pin"), ProjectFiles.read(files).parts.map { it.name }, "saved file by file, not as one file")

        Recovery(folder) { 100_000L }.recover(reopened, IllegalStateException("broken")) { }
        root.toFile().writeText("not a project")
        val apart = workspace()
        Recovery.restore(apart, folder.resolve("recovery.properties"), EvaluateNow)
        assertEquals(null, apart.documents.single().place, "one that cannot be read is saved where the user says")
    }
}
