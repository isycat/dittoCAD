package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartPlace
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A volume and a part lock as an element does (owner, 2026-11-20): Lock on one selected, or its row's open lock, keeps
 * it, and a part where it stands, until it is unlocked; an edit that would change it is refused and says why.
 */
@OptIn(ExperimentalTestApi::class)
class LockVolumesAndPartsTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")

    private fun session(): Pair<Session, Workspace> {
        val session = Session(Document.of(Part().adding("plate", plate).first), "lock")
        return session to Workspace(session)
    }

    @Test
    fun aLockedVolumeKeepsItselfUntilUnlocked() {
        val (session, workspace) = session()
        val id = session.part.features.single().id
        session.view.select(Selection.Feature(id))
        assertTrue(workspace.runCommand(LOCK))
        assertTrue(session.part.feature(id).locked)
        assertEquals(UNLOCK_TITLE, workspace.commands.single { it.id == LOCK }.lookIn(workspace).title)
        val before = session.part
        session.change(before.updating(id) { it.copy(definition = plate.copy(distance = "30 mm")) })
        assertEquals(before, session.part, "not changed")
        assertEquals("plate is locked", session.question()?.text, "asked as every lock is")
        session.update(id) { it.copy(name = "base") }
        assertEquals("base", session.part.feature(id).name, "a rename is no change a lock keeps")
        assertTrue(workspace.runCommand(LOCK))
        session.change(session.part.updating(id) { it.copy(definition = plate.copy(distance = "30 mm")) })
        assertEquals("30 mm", (session.part.feature(id).definition as ExtrudeFeature).distance, "unlocked, it changes")
    }

    @Test
    fun aLockedPartKeepsAllItHoldsAndWhereItStands() {
        val (session, workspace) = session()
        val id = session.active
        session.view.select(Selection.Part(id))
        assertTrue(workspace.runCommand(LOCK))
        assertTrue(session.document.partsById.getValue(id).locked)
        val before = session.document
        val feature = session.part.features.single().id
        session.change(session.part.updating(feature) { it.copy(definition = plate.copy(distance = "30 mm")) })
        assertEquals(before, session.document, "what it holds is kept")
        assertEquals("Part 1 is locked", session.question()?.text)
        assertEquals(null, session.view.refused, "never a That was not done card")
        session.changeDocument(before.copy(places = listOf(PartPlace(id, origin = listOf(9.0, 0.0, 0.0)))))
        assertEquals(before.places, session.document.places, "and where it stands")
    }

    @Test
    fun aLockIsSavedAndAnOldFileOpensUnlocked() {
        val (session, workspace) = session()
        session.view.select(Selection.Feature(session.part.features.single().id))
        assertTrue(workspace.runCommand(LOCK))
        val read = DocumentFormat.decode(DocumentFormat.encode(session.document))
        assertTrue(read.parts.single().features.single().locked, "kept in the file")
        val old = DocumentFormat.encode(Document.of(Part().adding("plate", plate).first))
        assertFalse(DocumentFormat.decode(old).parts.single().features.single().locked)
    }

    @Test
    fun aRowStandsTheSameSizePickedOrNotAndCtrlLLocksIt() = uiTest {
        val (session, workspace) = session()
        val id = session.part.features.single().id
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val row = { onNodeWithTag(VOLUME_ROW).fetchSemanticsNode().boundsInRoot }
        val unpicked = row()
        session.view.select(Selection.Feature(id))
        waitForIdle()
        assertEquals(unpicked, row(), "picked, the row keeps its size: no lock button comes (owner, 2026-11-20)")
        assertTrue(onAllNodesWithTag(LOCK_MARK, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(), "nothing locked, no mark")
        assertEquals("Ctrl+L", workspace.keymap.keysFor(LOCK))
        assertTrue(workspace.runKeys("Ctrl+L"))
        waitForIdle()
        assertTrue(session.part.feature(id).locked)
        onNodeWithTag(LOCK_MARK, useUnmergedTree = true).assertExists()
        assertTrue(workspace.runKeys("Ctrl+L"))
        assertFalse(session.part.feature(id).locked, "Ctrl+L again unlocks")
    }
}
