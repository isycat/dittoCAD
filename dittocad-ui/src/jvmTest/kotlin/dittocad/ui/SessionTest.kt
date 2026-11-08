package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.units.Quantity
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
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = workspace.front
        assertTrue(workspace.runKeys("Ctrl+Space"))
        assertTrue(workspace.paletteOpen)
        selectHoleWall(session)
        assertTrue(workspace.runKeys("Escape"))
        assertTrue(session.selection.isEmpty())
        assertTrue(!workspace.runKeys("Escape"), "clearing an empty selection is not available")
        workspace.keymap.bind("view.frame-all", "Ctrl+Space")
        session.camera = session.camera.orbited(1.0, 0.2)
        workspace.runKeys("Ctrl+Space")
        assertTrue(workspace.paletteOpen, "Ctrl+Space no longer toggles the palette once rebound")
        assertEquals(
            dittocad.viewport.Camera.framing(
                session.scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) },
            ),
            session.camera,
        )
    }

    @Test
    fun undoAndRedoStepThroughEditsAndANewEditDropsWhatWasUndone() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = workspace.front
        val original = session.document
        assertTrue(!workspace.runKeys("Ctrl+Z"), "nothing to undo before an edit")
        session.setParameter("hole", "6 mm")
        val edited = session.document
        assertTrue(workspace.runKeys("Ctrl+Z"))
        assertEquals(original, session.document)
        assertTrue(workspace.runKeys("Ctrl+Y"))
        assertEquals(edited, session.document)
        session.undo()
        session.setParameter("thickness", "10 mm")
        assertTrue(!session.canRedo, "an edit after an undo drops the undone edit")
    }

    @Test
    fun tabsOpenNewPartsCloseToTheirNeighbourAndNeverLeaveTheWindowEmpty() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(sample)
        assertTrue(workspace.runKeys("Ctrl+T"))
        workspace.newPart()
        assertEquals(listOf(SampleModel.TITLE, "Untitled part", "Untitled part 2"), workspace.sessions.map { it.title })
        assertTrue(workspace.front.scene.bodies.isEmpty(), "a new part is empty")
        workspace.show(workspace.sessions[1])
        workspace.close(workspace.front)
        assertEquals("Untitled part 2", workspace.front.title, "the tab after the closed one comes to front")
        workspace.move(1, 0)
        assertEquals(listOf("Untitled part 2", SampleModel.TITLE), workspace.sessions.map { it.title })
        workspace.sessions.toList().forEach(workspace::close)
        assertEquals(listOf("Untitled part"), workspace.sessions.map { it.title }, "closing the last tab leaves a new part")
    }
}
