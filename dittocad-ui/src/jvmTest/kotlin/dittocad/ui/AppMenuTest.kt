package dittocad.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The menu behind the hamburger holds files and the app alone (owner, 2026-12-02; docs/ux-standards.md): nothing the
 * title bar or the host's own menu has already, nothing that models, and on the start tab nothing that needs a document.
 */
class AppMenuTest {
    private fun titles(workspace: Workspace) = appMenuGroups(workspace).flatten().map { it.lookIn(workspace).title }

    @Test
    fun withADocumentItListsItsFilesCommandsAndNothingTheTitleBarTheHostsMenuOrTheModelHas() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val shown = titles(workspace)
        listOf("Save as project…", "Export…", PRINT_TITLE).forEach {
            assertTrue(it in shown, "$it is listed: $shown")
        }
        // New, Open, Save, Save as and Close are the host's menu's own.
        val host = setOf(Commands.NEW_DOCUMENT, Commands.OPEN, Commands.SAVE, Commands.SAVE_AS, Commands.CLOSE_TAB)
        val gone = host + setOf(Commands.UNDO, Commands.REDO, Commands.NEW_TAB, Commands.ADD_PART, DrawingCommands.NEW_DRAWING)
        assertEquals(emptyList(), appMenuGroups(workspace).flatten().map { it.id }.filter { it in gone }, "none of these")
    }

    @Test
    fun onTheStartTabItListsOnlyWhatRunsWithNoDocument() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        workspace.openStart()
        assertEquals(null, workspace.front, "the start tab is in front")
        val rows = appMenuGroups(workspace).flatten()
        assertEquals(emptyList(), rows.filterNot { workspace.available(it.id) }.map { it.id }, "nothing shown greyed")
        val shown = titles(workspace)
        listOf("Save", "Export…", PRINT_TITLE, "Close tab", "Refresh imports").forEach {
            assertTrue(it !in shown, "$it is not listed with no document: $shown")
        }
    }

    @Test
    fun printRunsOnCtrlP() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        assertEquals("Ctrl+P", workspace.keymap.keysFor(Commands.SEND_TO_SLICER))
    }
}
