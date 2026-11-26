package dittocad.desktop

import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.ui.DesktopFiles
import dittocad.ui.EvaluateNow
import dittocad.ui.FilePreferences
import dittocad.ui.Pickables
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.picked
import dittocad.ui.picks
import dittocad.viewport.Camera
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A failure in the window's composition writes every document open and starts the app again on them: each reopens as it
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
}
