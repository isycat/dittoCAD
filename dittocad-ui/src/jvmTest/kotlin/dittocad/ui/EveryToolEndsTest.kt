package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Owner report 658. Every command in the registry that opens a tool, from a part with nothing picked or a face picked,
 * ends with Escape, the document as it was, and with Enter, applied and closed: no hand-written list to miss one.
 */
class EveryToolEndsTest {
    private fun fresh(pickFace: Boolean): Pair<Workspace, Session> {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        if (pickFace) session.view.select(Selection.Faces(listOf(session.view.shown.faces.first())))
        return Workspace(session) to session
    }

    /** Every command that, run where [pickFace] says, leaves a tool open. */
    private fun opening(pickFace: Boolean): List<String> = fresh(pickFace).first.commands.map { it.id }.filter { id ->
        val (workspace, session) = fresh(pickFace)
        workspace.runCommand(id) && session.toolOpen
    }

    @Test
    fun everyToolOpenedEndsWithEscapeLeavingTheDocumentAsItWas() {
        listOf(false, true).forEach { pickFace ->
            val tools = opening(pickFace)
            assertTrue(Commands.ADD_CYLINDER in tools || pickFace, "Add cylinder opens as a tool")
            val left = tools.filter { id ->
                val (workspace, session) = fresh(pickFace)
                val before = session.document
                workspace.runCommand(id)
                workspace.runKeys("Escape")
                session.toolOpen || session.document != before
            }
            assertEquals(emptyList(), left, "tools Escape did not take back (face picked: $pickFace)")
        }
    }

    /** Enter applies what is open, or, where it waits for picks with nothing to make yet, says what to pick. */
    @Test
    fun everyToolOpenedEndsWithEnterOrSaysWhatItWaitsFor() {
        listOf(false, true).forEach { pickFace ->
            val left = opening(pickFace).filter { id ->
                val (workspace, session) = fresh(pickFace)
                workspace.runCommand(id)
                session.view.announced = null
                workspace.runKeys("Enter")
                session.toolOpen && session.view.announced == null
            }
            assertEquals(emptyList(), left, "tools Enter neither closed nor said why (face picked: $pickFace)")
        }
    }

    @Test
    fun aCylinderAddedIsKeptByEnter() {
        val (workspace, session) = fresh(false)
        val before = session.part.features.size
        workspace.runCommand(Commands.ADD_CYLINDER)
        workspace.runKeys("Enter")
        assertEquals(before + 1, session.part.features.size, "the cylinder is kept")
    }
}
