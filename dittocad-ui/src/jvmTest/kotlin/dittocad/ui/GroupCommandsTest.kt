package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMultiModalInput
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ctrl+G groups what is selected into a new element and Ctrl+Alt+G ungroups (owner report 323; Ctrl+Shift+G unlinks, the owner's key for it): rows picked together
 * with Ctrl, under one element or several, each action one undo step, every volume where it stood.
 */
@OptIn(ExperimentalTestApi::class)
class GroupCommandsTest {
    private val boss = ElementId("E1")
    private val plate = FeatureId("F1")
    private val disc = FeatureId("F2")

    private fun ComposeUiTest.row(tag: String, name: String) = onNode(hasTestTag(tag) and hasText(name, substring = true))

    private fun bounds(session: Session) = session.evaluation.bodies.mapValues { it.value.bounds }

    @Test
    fun rowsPickedWithCtrlGroupIntoANewElementAsOneUndo() = uiTest {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(bracket)
        setContent { App(workspace) }
        val before = bounds(bracket)
        row(VOLUME_ROW, "plate").performClick()
        row(ELEMENT_ROW, "boss").performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { click() }
            key { keyUp(Key.CtrlLeft) }
        }
        waitForIdle()
        assertEquals(Selection.Rows(listOf(Selection.Feature(plate), Selection.Element(boss))), bracket.view.selection)
        onNode(hasContentDescription("Group into a new element (Ctrl+G)")).assertExists()
        onNode(hasContentDescription("Ungroup (Ctrl+Alt+G)")).assertExists()
        assertTrue(workspace.runKeys("Ctrl+G"))
        waitForIdle()
        val group = bracket.part.elements.single { it.id != boss }
        assertNull(group.parent)
        assertEquals(group.id, bracket.part.feature(plate).element)
        assertEquals(group.id, bracket.part.element(boss).parent)
        assertEquals(boss, bracket.part.feature(disc).element, "what the boss holds stays in it")
        assertEquals(Selection.Element(group.id), bracket.view.selection)
        // Combine children on (report 636): the plate and the boss on it are one solid, standing where they stood.
        val whole = before.values.reduce { all, next -> all.union(next) }
        assertEquals(whole, bounds(bracket).values.single(), "everything stands where it stood")
        assertEquals("Group into ${group.name}", bracket.undoSteps.first())
        bracket.undo()
        assertEquals(listOf(boss), bracket.part.elements.map { it.id }, "one undo takes it back")
        assertNull(bracket.part.feature(plate).element)
    }

    @Test
    fun ungroupingCarriesAVolumeOutAndDissolvesAnElementTogether() {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        val workspace = Workspace(bracket)
        val (nested, inner) = bracket.part.addingElement("inner", boss)
        bracket.change(nested.updating(FeatureId("F3")) { it.copy(element = inner) })
        val before = bounds(bracket)
        bracket.view.select(Selection.Rows(listOf(Selection.Element(inner), Selection.Feature(disc))))
        assertTrue(workspace.runKeys("Ctrl+Alt+G"))
        assertTrue(bracket.part.elements.none { it.id == inner }, "the element dissolved")
        assertEquals(boss, bracket.part.feature(FeatureId("F3")).element, "what it held in its place")
        assertNull(bracket.part.feature(disc).element, "the volume carried out of the boss")
        assertEquals(before, bounds(bracket))
        assertEquals(Selection.Rows(listOf(Selection.Feature(disc), Selection.Feature(FeatureId("F3")))), bracket.view.selection)
        assertEquals("Ungroup 2", bracket.undoSteps.first())
        bracket.undo()
        assertEquals(inner, bracket.part.feature(FeatureId("F3")).element, "one undo takes it back")
        assertEquals(boss, bracket.part.feature(disc).element)
    }

    @Test
    fun bothShortcutsAreInCommandsAndCanBeChanged() {
        val workspace = Workspace(Session(BracketModel.document(), BracketModel.TITLE))
        assertEquals("Ctrl+G", workspace.keymap.keysFor(Commands.GROUP))
        assertEquals("Ctrl+Alt+G", workspace.keymap.keysFor(Commands.UNGROUP))
        assertEquals("Ctrl+Shift+G", workspace.keymap.keysFor(Commands.UNLINK), "the owner's key for breaking a link")
        assertTrue(Commands.STANDARD.any { it.id == Commands.GROUP } && Commands.STANDARD.any { it.id == Commands.UNGROUP })
        workspace.front?.view?.select(Selection.Element(boss))
        assertTrue(Commands.GROUP in menuGroups(workspace).flatten().map { it.id }, "in the element's menu")
        assertTrue(Commands.UNGROUP in menuGroups(workspace).flatten().map { it.id })
    }

    @Test
    fun ctrlClickingAPickedRowTakesItOut() {
        val two = Selection.Rows(listOf(Selection.Feature(plate), Selection.Element(boss)))
        assertEquals(Selection.Feature(plate), toggledRow(two, Selection.Element(boss)))
        assertEquals(two, toggledRow(Selection.Feature(plate), Selection.Element(boss)))
        assertEquals(Selection.Element(boss), toggledRow(Selection.Empty, Selection.Element(boss)))
    }
}
