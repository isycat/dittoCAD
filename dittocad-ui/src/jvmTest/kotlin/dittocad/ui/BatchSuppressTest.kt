package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Owner report 643. Several features picked are suppressed, and applied again, together:
 * one step each, offered wherever one feature's are (the right button's menu, the palette and the action bar are all
 * made from the commands).
 */
class BatchSuppressTest {
    private fun workspace(): Pair<Workspace, Session> {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        return Workspace(session) to session
    }

    @Test
    fun severalElementsAreSuppressedAndUnsuppressedInOneStepEach() {
        val (workspace, session) = workspace()
        val picked = session.part.features.take(2).map { it.id }
        session.view.select(Selection.Rows(picked.map(Selection::Feature)))
        assertTrue(workspace.available(Commands.SUPPRESS_FEATURE))
        assertTrue(workspace.runCommand(Commands.SUPPRESS_FEATURE))
        assertTrue(picked.all { session.part.feature(it).suppressed })
        assertEquals("Suppress 2 elements", session.undoSteps.first())
        session.view.select(Selection.Rows(picked.map(Selection::Feature)))
        assertTrue(workspace.runCommand(Commands.SUPPRESS_FEATURE), "now Unsuppress")
        assertTrue(picked.none { session.part.feature(it).suppressed })
        assertEquals("Unsuppress 2 elements", session.undoSteps.first())
        session.undo()
        assertTrue(picked.all { session.part.feature(it).suppressed }, "one undo, both suppressed again")
    }

    @Test
    fun withSomeSuppressedBothSuppressAndUnsuppressAreOffered() {
        val (workspace, session) = workspace()
        val picked = session.part.features.take(2).map { it.id }
        session.setSuppressed(listOf(picked.first()), true)
        session.view.select(Selection.Rows(picked.map(Selection::Feature)))
        assertTrue(workspace.available(Commands.SUPPRESS_FEATURE))
        assertTrue(workspace.available(Commands.UNSUPPRESS_FEATURES))
        assertTrue(workspace.runCommand(Commands.UNSUPPRESS_FEATURES))
        assertTrue(picked.none { session.part.feature(it).suppressed })
        session.view.select(Selection.Rows(picked.map(Selection::Feature)))
        assertFalse(workspace.available(Commands.UNSUPPRESS_FEATURES), "none suppressed: Suppress alone")
    }
}
