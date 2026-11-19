package dittocad.ui

import dittocad.model.document.CodeFeature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The elements panel folds by key as a code editor does, and a code element is added as any other volume is. */
class FoldKeysAndCodeTest {
    @Test
    fun ctrlMinusAndPlusFoldAndOpenThePickedRowsAndWithShiftEveryRow() {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(session)
        val boss = session.part.elements.single()
        assertEquals("Ctrl+-", workspace.keymap.keysFor(Commands.FOLD))
        assertEquals("Ctrl+=", workspace.keymap.keysFor(Commands.UNFOLD))
        assertEquals("Ctrl+Shift+-", workspace.keymap.keysFor(Commands.FOLD_ALL))
        assertEquals("Ctrl+Shift+=", workspace.keymap.keysFor(Commands.UNFOLD_ALL))
        session.view.select(Selection.Element(boss.id))
        assertTrue(workspace.runCommand(Commands.UNFOLD), "an element stands folded: it opens")
        assertEquals(true, session.view.folds.opened[boss.id])
        assertTrue(workspace.runCommand(Commands.FOLD))
        assertEquals(false, session.view.folds.opened[boss.id])
        assertTrue(!workspace.runCommand(Commands.FOLD), "folded already: nothing to fold")
        assertEquals(boss.id, (session.view.selection as Selection.Element).id, "the pick stays")
        assertTrue(workspace.runCommand(Commands.UNFOLD_ALL))
        assertEquals(true, session.view.folds.opened[boss.id], "every row opened")
        assertTrue(workspace.runCommand(Commands.FOLD_ALL))
        assertEquals(false, session.view.folds.opened[boss.id], "every row folded")
    }

    @Test
    fun addCodeElementAddsAVolumeWrittenAsCode() {
        val session = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(session)
        session.view.select(Selection.Empty)
        assertTrue(menuGroups(workspace).flatten().any { it.id == Commands.ADD_CODE }, "offered on the empty space's menu")
        val bodies = session.evaluation.bodies.size
        assertTrue(workspace.runCommand(Commands.ADD_CODE))
        assertIs<CodeFeature>(session.part.features.last().definition)
        assertEquals(bodies + 1, session.evaluation.bodies.size, "its volume made")
        assertEquals(Selection.Feature(session.part.features.last().id), session.view.selection, "picked, its code in the inspector")
    }
}
