package dittocad.app

import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.units.Quantity
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sample model as the app holds it, edited the ways the interface edits it, and drawn off-screen. */
class SessionTest {
    private val cut = FeatureId("F3")

    @Test
    fun theSampleHoleCutsTheVisualPlateAndTheCodeBlock() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertEquals(listOf(BodyId("F1"), BodyId("F2/block")), session.evaluation.targetsOf(cut)!!.targets)
    }

    @Test
    fun editsThroughControlsAndExcludesKeepTheSelectionAndTheTargetsConsistent() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        selectHoleWall(session)
        val wall = session.selection.single().face.name
        session.setControl(FeatureId("F2"), "size", Quantity.length(50.0))
        val code = session.document.feature(FeatureId("F2")).definition as FeatureDefinition.Code
        assertEquals("param size = 50 mm", code.source.lines().first())
        assertEquals(
            wall,
            session.selection.single().face.name,
            "the selected face keeps its identity through the edit",
        )
        session.toggleExclude(cut, BodyId("F2/block"))
        assertEquals(listOf(BodyId("F1")), session.evaluation.targetsOf(cut)!!.targets)
        session.toggleExclude(cut, BodyId("F2/block"))
        assertEquals(listOf(BodyId("F1"), BodyId("F2/block")), session.evaluation.targetsOf(cut)!!.targets)
    }

    @Test
    fun commandsRankByTypedSubsequence() {
        assertEquals(
            listOf("Frame all", "Clear selection"),
            rank("fa", listOf("Clear selection", "Frame all")).take(1) + rank("cls", listOf("Clear selection")),
        )
        val keymap = Keymap()
        keymap.bind("view.frame-all", "Ctrl+Space")
        assertEquals("view.frame-all", keymap.commandFor("Ctrl+Space"))
        assertEquals(null, keymap.keysFor("view.command-box"), "rebinding a key takes it from the command that had it")
    }

    @Test
    fun keysRunWhateverTheKeymapBindsThemTo() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        assertTrue(session.runKeys("Ctrl+Space"))
        assertTrue(session.commandBoxOpen)
        selectHoleWall(session)
        assertTrue(session.runKeys("Escape"))
        assertTrue(session.selection.isEmpty())
        assertTrue(!session.runKeys("Escape"), "clearing an empty selection is not available")
        session.keymap.bind("view.frame-all", "Ctrl+Space")
        session.camera = session.camera.orbited(1.0, 0.2)
        session.runKeys("Ctrl+Space")
        assertTrue(session.commandBoxOpen, "Ctrl+Space no longer opens the command box once rebound")
        assertEquals(
            dittocad.viewport.Camera.framing(
                session.scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) },
            ),
            session.camera,
        )
    }

    @Test
    fun theWindowContentRendersOffScreen() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        selectHoleWall(session)
        val file = File(System.getProperty("java.io.tmpdir"), "dittocad-snapshot-test.png")
        writeSnapshot(session, file, width = 1200, height = 760)
        assertTrue(file.length() > 10_000, "the snapshot is ${file.length()} bytes")
        file.delete()
    }
}
