package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Hiding, showing and isolating are each a step undo takes back, and isolating is left as it was entered (report 362). */
class IsolateUndoTest {
    private val session = Session(
        Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm")).first
            .adding(
                "post",
                ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "30 mm", origin = listOf("60 mm", "0 mm", "0 mm")),
            ).first
            .adding(
                "pin",
                ExtrudeFeature(ProfileDefinition.Rectangle("2 mm", "2 mm"), "5 mm", origin = listOf("-60 mm", "0 mm", "0 mm")),
            ).first,
        "plate",
    )
    private val workspace = Workspace(session)
    private val plate = Selection.Feature(FeatureId("F1"))
    private val post = Selection.Feature(FeatureId("F2"))

    private fun hideThenIsolate() {
        session.view.select(plate)
        assertTrue(workspace.runCommand(Commands.HIDE))
        session.view.select(post)
        assertTrue(workspace.runCommand(Commands.ISOLATE))
        assertEquals(setOf(BodyId("F1"), BodyId("F3")), session.view.hidden)
        assertTrue(session.view.isolated)
    }

    @Test
    fun undoTakesBackIsolatingThenHidingAndRedoPutsThemBack() {
        hideThenIsolate()
        assertEquals(listOf("Isolated view", "Hide"), session.undoSteps.take(2))
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(setOf(BodyId("F1")), session.view.hidden, "what was hidden before isolating")
        assertFalse(session.view.isolated)
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(emptySet(), session.view.hidden)
        assertTrue(workspace.runCommand(Commands.REDO))
        assertTrue(workspace.runCommand(Commands.REDO))
        assertEquals(setOf(BodyId("F1"), BodyId("F3")), session.view.hidden, "isolated again")
    }

    @Test
    fun escapeAndIsolateAgainEachStopIsolating() {
        hideThenIsolate()
        val isolate = workspace.commands.first { it.id == Commands.ISOLATE }
        assertEquals(STOP_ISOLATING, isolate.lookIn(workspace).title, "on what is isolated, it stops")
        assertTrue(workspace.runCommand(Commands.ISOLATE))
        assertEquals(setOf(BodyId("F1")), session.view.hidden)
        assertEquals("Isolated view", isolate.lookIn(workspace).title)

        assertTrue(workspace.runCommand(Commands.ISOLATE))
        session.view.select(Selection.Empty)
        assertTrue(workspace.runCommand(Commands.BACK), "Escape with nothing selected")
        assertEquals(setOf(BodyId("F1")), session.view.hidden)
        assertFalse(session.view.isolated)
    }

    @Test
    fun showAllIsUndoneAndInterleavesWithEdits() {
        session.view.select(plate)
        assertTrue(workspace.runCommand(Commands.HIDE))
        session.update(FeatureId("F2")) { it.copy(name = "mast") }
        assertTrue(workspace.runCommand(Commands.SHOW_ALL))
        assertEquals(emptySet(), session.view.hidden)
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(setOf(BodyId("F1")), session.view.hidden, "show all undone")
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals("post", session.part.features.single { it.id == FeatureId("F2") }.name, "then the edit")
        assertEquals(setOf(BodyId("F1")), session.view.hidden)
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(emptySet(), session.view.hidden, "then the hide")
    }
}
