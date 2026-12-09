package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Report 487. A locked element keeps
 * all it holds, however deep, and where it stands until it is unlocked; an edit that would change it is refused and
 * says why; locking is one undo step, and its row shows the lock, which unlocks it.
 */
@OptIn(ExperimentalTestApi::class)
class LockTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")

    /** A composite "outer" holding "inner", which holds a plate. */
    private fun session(): Pair<Session, Workspace> {
        val (one, outer) = Part().addingElement("outer")
        val (two, inner) = one.addingElement("inner", outer)
        val session = Session(two.adding("plate", plate, element = inner).first, "lock")
        return session to Workspace(session)
    }

    @Test
    fun aLockedCompositeKeepsAllItHoldsUntilUnlocked() {
        val (session, workspace) = session()
        val outer = session.part.elements.first { it.name == "outer" }.id
        session.view.select(Selection.Element(outer))
        assertTrue(workspace.runCommand(LOCK))
        assertTrue(session.part.element(outer).locked)
        assertEquals("Lock outer", session.undoSteps.first())
        assertEquals(UNLOCK_TITLE, workspace.commands.single { it.id == LOCK }.lookIn(workspace).title, "offered as Unlock now")

        val before = session.part
        val plateId = before.features.single().id
        session.change(before.updating(plateId) { it.copy(definition = plate.copy(distance = "30 mm")) })
        assertEquals(before, session.part, "a feature two elements deep is not changed")
        assertEquals("outer is locked", session.question()?.text, "and asks to unlock it")
        session.change(
            before.copy(
                elements = before.elements.map {
                    if (it.id ==
                        outer
                    ) {
                        it.copy(origin = listOf("5 mm", "0 mm", "0 mm"))
                    } else {
                        it
                    }
                },
            ),
        )
        assertEquals(before, session.part, "nor is where it stands")
        session.change(before.adding("more", plate, element = before.elements.first { it.name == "inner" }.id).first)
        assertEquals(before, session.part, "nor is anything added in it")
        session.renameElement(outer, "frame")
        assertEquals("frame", session.part.element(outer).name, "a rename is no change a lock keeps")

        session.view.select(Selection.Element(outer))
        assertTrue(workspace.runCommand(LOCK))
        assertFalse(session.part.element(outer).locked)
        session.change(session.part.updating(plateId) { it.copy(definition = plate.copy(distance = "30 mm")) })
        assertEquals("30 mm", (session.part.feature(plateId).definition as ExtrudeFeature).distance, "unlocked, it changes")
    }

    @Test
    fun aLockedRowIsMarkedAndCtrlLUnlocksIt() = uiTest {
        val (session, workspace) = session()
        val outer = session.part.elements.first { it.name == "outer" }.id
        session.change(session.part.copy(elements = session.part.elements.map { if (it.id == outer) it.copy(locked = true) else it }))
        setContent { DittoScreen(workspace) }
        onNodeWithTag(LOCK_MARK, useUnmergedTree = true).assertExists()
        session.view.select(Selection.Element(outer))
        assertTrue(workspace.runKeys("Ctrl+L"))
        waitForIdle()
        assertFalse(session.part.element(outer).locked)
    }
}
