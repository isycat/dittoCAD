package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import dittocad.model.document.Operation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Instances, their unlinking and an element's Combine children, held to the UX standards' checklist (docs/ux-standards.md, §11):
 * each a command with keys of its own, a new instance opening with its name to type, each one undo step named in the
 * words of terminology.md.
 */
@OptIn(ExperimentalTestApi::class)
class InstanceStandardsTest {
    private fun workspace() = Workspace(Session(BracketModel.document(), BracketModel.TITLE))

    @Test
    fun instanceIsACommandWithKeysOfItsOwn() {
        val workspace = workspace()
        val command = workspace.commands.single { it.id == INSTANCE }
        assertEquals("Copy as instance", command.title)
        workspace.keymap.keymap.copy("Mine")
        workspace.keymap.bind(INSTANCE, "Ctrl+Alt+I")
        assertEquals("Ctrl+Alt+I", workspace.keymap.keysFor(INSTANCE), "rebindable in Settings (Keys)")
        val session = checkNotNull(workspace.front)
        assertFalse(command.available(workspace), "nothing picked, nothing to place again")
        session.view.select(Selection.Element(session.part.elements.single().id))
        assertTrue(command.available(workspace))
    }

    @Test
    fun aNewInstanceIsAnElementOpenWithItsNameToTypeAndIsOneNamedUndoStep() {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        val boss = session.part.elements.single()
        val before = session.part
        session.view.select(Selection.Element(boss.id))
        assertTrue(workspace.runCommand(INSTANCE))
        val instance = session.part.elements.single { it.link != null }
        assertEquals(boss.id, instance.link?.source, "an element linked to its source, no kind of its own")
        assertEquals(before.features, session.part.features, "no feature added")
        assertEquals(Selection.Element(instance.id), session.view.selection, "the instance is picked")
        assertEquals(Selection.Element(instance.id), session.view.renaming, "with its name open to type")
        assertEquals("Add ${instance.name}", session.undoSteps.first())
        session.undo()
        assertEquals(before, session.part, "one undo")
    }

    @Test
    fun goingIntoAnInstanceGoesIntoItsSourceWhereItsEditsAreMade() {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        val boss = session.part.elements.single()
        session.view.select(Selection.Element(boss.id))
        workspace.runCommand(INSTANCE)
        val instance = session.part.elements.single { it.link != null }
        session.view.enter(instance.id)
        assertEquals(boss.id, session.view.editing, "an edit of an instance is made on its source")
    }

    @Test
    fun unlinkingAnInstanceIsOneNamedUndoStep() {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        val boss = session.part.elements.single()
        session.view.select(Selection.Element(boss.id))
        workspace.runCommand(INSTANCE)
        val instance = session.part.elements.single { it.link != null }
        val linked = session.part
        session.view.select(Selection.Element(instance.id))
        assertFalse(workspace.runCommand(Commands.UNLINK), "being an instance is no link to cut")
        assertTrue(workspace.runCommand(Commands.MAKE_INDEPENDENT), "Make independent, as for any instance")
        assertTrue(session.part.elements.none { it.link != null })
        assertTrue(session.part.features.any { it.element == instance.id }, "it holds a copy of its own")
        assertEquals("Unlink ${instance.name}", session.undoSteps.first())
        session.undo()
        assertEquals(linked, session.part, "one undo")
    }

    @Test
    fun combineChildrenIsASwitchOnTheElementAndOneNamedUndoStep() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        val boss = session.part.elements.single()
        session.view.select(Selection.Element(boss.id))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNodeWithTag("$COMBINE_CHILDREN_TAG:${boss.id.value}").performClick()
        waitForIdle()
        assertFalse(session.part.element(boss.id).joined)
        assertEquals("Turn Combine children off for ${boss.name}", session.undoSteps.first())
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertNotNull(session.part.element(boss.id).takeIf { it.joined }, "one undo")
    }

    /** A composite element's one volume adds, cuts or intersects as a volume's does, set by the same Type (owner, 2026-11-25). */
    @Test
    fun anElementsTypeMakesItAddCutOrIntersectAndIsOneNamedUndoStep() = uiTest {
        val workspace = workspace()
        val session = checkNotNull(workspace.front)
        val boss = session.part.elements.single()
        assertEquals(2, session.evaluation.bodies.size, "the plate and the boss, each its own")
        session.view.select(Selection.Element(boss.id))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        onNode(
            hasContentDescription(Makes.ADD.label) and hasClickAction() and
                hasAnyAncestor(hasTestTag("$ELEMENT_MAKES_TAG:${boss.id.value}")),
        ).performClick()
        waitForIdle()
        assertEquals(Operation.Add(), session.part.element(boss.id).operation)
        assertEquals("Make ${boss.name} an add", session.undoSteps.first())
        assertEquals(1, session.evaluation.bodies.size, "the boss added to the plate it stands on")
        onNodeWithTag("$ACTS_ON:F1").assertExists()
        assertTrue(workspace.runCommand(Commands.UNDO))
        assertEquals(Operation.NewBody, session.part.element(boss.id).operation, "one undo")
    }
}
