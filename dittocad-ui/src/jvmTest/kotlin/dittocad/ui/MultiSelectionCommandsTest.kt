package dittocad.ui

import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every action takes the whole selection (docs/ux-standards.md): an action that acts on each of two things picked alone
 * acts on both picked together, in the elements panel or on the model; Delete deletes all of it, one step to undo.
 */
class MultiSelectionCommandsTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(session)
    private val features = listOf(Selection.Feature(FeatureId("F1")), Selection.Feature(FeatureId("F2")))

    private fun acts(command: Command, selection: Selection): Boolean {
        session.view.select(selection)
        return command.available(workspace) && command.actsOnPicks(workspace)
    }

    /** The selection commands that act on each of [singles] alone but not on them [together]. */
    private fun singleOnly(singles: List<Selection>, together: Selection): List<String> =
        workspace.commands.filter { it.forSelection && it.id !in ONE_AT_A_TIME }.mapNotNull { command ->
            command.id.takeIf { singles.all { acts(command, it) } && !acts(command, together) }
        }

    @Test
    fun anActionOnEachOfTwoThingsActsOnBothPickedTogether() {
        assertEquals(emptyList(), singleOnly(features, Selection.Rows(features)), "rows of the elements panel")
        val bodies = session.evaluation.bodies.keys.take(2)
        assertEquals(emptyList(), singleOnly(bodies.map(Selection::Body), Selection.Bodies(bodies)), "volumes picked on the model")
        session.addPart()
        session.view.enterPart(null)
        val parts = session.document.parts.map { Selection.Part(it.id) }
        assertEquals(emptyList(), singleOnly(parts, Selection.Rows(parts)), "parts of the document")
    }

    @Test
    fun deleteTakesEveryVolumePickedOnTheModelAsOneStep() {
        val before = session.document
        val steps = session.historyLength
        val bodies = session.evaluation.bodies.keys.toList()
        assertTrue(bodies.size >= 2, "$bodies")
        session.view.select(Selection.Bodies(bodies))
        assertTrue(workspace.runCommand(Commands.DELETE), "Delete acts on several volumes picked on the model")
        session.view.deleteOffer?.let { offer -> session.deleteQuestion(offer).answers.first().give() }
        assertEquals(emptyMap(), session.evaluation.bodies, "every volume picked is gone")
        assertEquals(steps + 1, session.historyLength, "as one step")
        session.undo()
        assertEquals(before, session.document, "and one undo brings all of them back")
    }

    @Test
    fun deleteTakesEveryRowPickedAndThePartsOfTheDocument() {
        session.view.select(Selection.Rows(features))
        assertTrue(workspace.runCommand(Commands.DELETE))
        session.view.deleteOffer?.let { offer -> session.deleteQuestion(offer).answers.first().give() }
        assertTrue(session.part.features.none { it.id in features.map(Selection.Feature::id) }, "both rows deleted")
        session.addPart()
        session.addPart()
        session.view.enterPart(null)
        val parts = session.document.parts.map { it.id }
        session.view.select(Selection.Rows(parts.take(2).map(Selection::Part)))
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertEquals(parts.drop(2), session.document.parts.map { it.id }, "both parts deleted, the third kept")
        session.view.select(Selection.Rows(session.document.parts.map { Selection.Part(it.id) }))
        assertTrue(!workspace.runCommand(Commands.DELETE), "a document keeps its last part")
    }

    @Test
    fun duplicateAndCopyAsInstanceTakeEveryRowPickedAsOneStep() {
        val steps = session.historyLength
        val count = session.part.features.size
        session.view.select(Selection.Rows(features))
        assertTrue(workspace.runCommand(Commands.DUPLICATE), "Duplicate acts on two rows picked")
        assertEquals(count + 2, session.part.features.size, "both rows duplicated")
        assertEquals(steps + 1, session.historyLength, "as one step")
        val picked = session.view.selection.items
        assertEquals(2, picked.size, "and both copies picked: $picked")
        assertTrue(picked.none { it in features }, "the copies, not the rows copied: $picked")
        session.addPart()
        session.view.enterPart(null)
        val parts = session.document.parts.map { it.id }
        session.view.select(Selection.Rows(parts.map(Selection::Part)))
        val before = session.historyLength
        assertTrue(workspace.runCommand(INSTANCE), "Copy as instance acts on two parts picked")
        assertEquals(parts.size * 2, session.document.parts.size, "an instance of each")
        assertEquals(before + 1, session.historyLength, "as one step")
    }

    private companion object {
        /**
         * The selection commands that act on one thing by their nature, each with why: what opens one editor, names one
         * thing, or writes one thing from one. Everything else must take the whole selection.
         */
        val ONE_AT_A_TIME = setOf(
            // Opens one element to edit in place.
            Commands.EDIT_ELEMENT,
            // Names one thing, in place.
            Commands.RENAME,
            // Writes one code element from one feature's definition.
            CONVERT,
            // Opens one part's material in the inspector.
            PART_MATERIAL,
        )
    }
}
