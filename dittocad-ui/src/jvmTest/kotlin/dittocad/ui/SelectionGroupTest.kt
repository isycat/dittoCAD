package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DocumentFormat
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * docs/ux-standards.md §7: Ctrl and a digit set a selection group, the digit selects it, Shift and the digit adds it; the
 * group's name shows at the heads-up place while it is selected, edited in place; setting it keeps its name and setting
 * it empty lets it go; a group follows edits as the selection does. The standard views moved to the number pad.
 */
@OptIn(ExperimentalTestApi::class)
class SelectionGroupTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val view = sample.view
    private val plate get() = sample.evaluation.solids.getValue(BodyId("F1"))
    private val corners get() = plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinctBy { it.position }

    private fun corner(index: Int) = VertexKey("F1", corners[index], emptySet())

    @Test
    fun aDigitSelectsWhatCtrlAndItSetAndShiftAddsIt() {
        view.select(Selection.Vertices(listOf(corner(0), corner(1))))
        workspace.runKeys("Ctrl+3")
        assertEquals(3, sample.groupShown, "set, it is the group selected")
        assertEquals("Group 3", sample.groupName(3))
        view.select(Selection.Vertices(listOf(corner(2))))
        assertNull(sample.groupShown, "picking anything else ends it")
        workspace.runKeys("Ctrl+4")
        view.select(Selection.Empty)
        workspace.runKeys("3")
        assertEquals(Selection.Vertices(listOf(corner(0), corner(1))), view.selection)
        assertEquals(3, sample.groupShown)
        workspace.runKeys("Shift+4")
        assertEquals(Selection.Vertices(listOf(corner(0), corner(1), corner(2))), view.selection, "Shift adds the group")
        assertNull(sample.groupShown)
        assertEquals(false, workspace.runKeys("5"), "a group with nothing in it does nothing")
    }

    @Test
    fun settingKeepsTheNameAndSettingEmptyLetsItGo() {
        view.select(Selection.Vertices(listOf(corner(0))))
        workspace.runKeys("Ctrl+1")
        sample.renameGroup(1, "Bolt holes")
        view.select(Selection.Vertices(listOf(corner(1))))
        workspace.runKeys("Ctrl+1")
        assertEquals("Bolt holes", sample.groupName(1), "set again, it keeps its name")
        assertEquals(Selection.Vertices(listOf(corner(1))), sample.groupOf(1)?.picked)
        sample.renameGroup(1, "  ")
        assertEquals("Group 1", sample.groupName(1), "a blank name gives back the number's")
        sample.renameGroup(1, "Bolt holes")
        view.select(Selection.Empty)
        workspace.runKeys("Ctrl+1")
        assertNull(sample.groupOf(1), "set with nothing selected, it empties")
        view.select(Selection.Vertices(listOf(corner(0))))
        workspace.runKeys("Ctrl+1")
        assertEquals("Group 1", sample.groupName(1), "and its name went with it")
    }

    @Test
    fun aGroupFollowsEditsAndWhatIsGoneDropsOut() {
        sample.add("plane", ConstructionFeature(Datum.Plane()))
        val plane = sample.part.features.last().id
        view.select(Selection.Feature(plane))
        workspace.runKeys("Ctrl+2")
        assertNotNull(sample.groupOf(2))
        workspace.runCommand(Commands.UNDO)
        assertNull(sample.groupOf(2), "the plane is gone, and the group with nothing left goes")
    }

    @Test
    fun groupsAreSavedWithTheDocumentAndFoundAgainWhenItOpens() {
        val hole = view.shown.faces.first { it.body == "F1" && it.face.surface is dittocad.kernel.geometry.Cylinder }
        val vertex = Pickables(view.shown).vertices.keys.first { it.body == "F1" }
        view.select(Selection.Mixed(listOf(hole), emptyList(), listOf(vertex), emptyList()))
        assertEquals(false, sample.dirty)
        workspace.runKeys("Ctrl+2")
        sample.renameGroup(2, "Bore and corner")
        assertEquals(true, sample.dirty, "a group set is a change to save")
        view.select(Selection.Body(BodyId("F1")))
        workspace.runKeys("Ctrl+5")
        val kept = sample.groupOf(2)!!.picked.savedPicks()
        val text = DocumentFormat.encode(sample.saving())
        sample.markSaved(SampleModel.TITLE, null)
        assertEquals(false, sample.dirty)
        val opened = Session(DocumentFormat.decode(text), SampleModel.TITLE)
        assertEquals(false, opened.dirty, "opened, nothing has changed")
        assertEquals("Bore and corner", opened.groupName(2))
        assertEquals(kept, opened.groupOf(2)?.picked?.savedPicks(), "found again by the faces they lie on")
        assertEquals(Selection.Body(BodyId("F1")), opened.groupOf(5)?.picked)
        assertEquals(DocumentFormat.decode(text).groups, opened.saving().groups, "saved again as they were")
    }

    @Test
    fun theStandardViewsAreOnTheNumberPad() {
        assertEquals(Commands.viewCommand(StandardView.FRONT), workspace.keymap.commandFor("Num 1", setOf(KeyScope.ALL)))
        assertEquals(Commands.viewCommand(StandardView.BACK), workspace.keymap.commandFor("Ctrl+Num 1", setOf(KeyScope.ALL)))
        assertEquals(SelectionGroups.selectCommand(1), workspace.keymap.commandFor("1", setOf(KeyScope.ALL)))
    }

    @Test
    fun theNameIsEditedWhereItShows() = uiTest {
        view.select(Selection.Vertices(listOf(corner(0))))
        workspace.runKeys("Ctrl+7")
        setContent { DittoScreen(workspace) }
        onNodeWithTag(GROUP_NAME).assertExists()
        onNodeWithText("Group 7").assertExists()
        onNodeWithContentDescription(RENAME_GROUP).performClick()
        waitForIdle()
        onNode(textOf(hasTestTag(GROUP_RENAME))).performTextReplacement("Corners")
        onNode(textOf(hasTestTag(GROUP_RENAME))).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("Corners", sample.groupName(7))
        onNodeWithTag(GROUP_RENAME).assertDoesNotExist()
        onNodeWithText("Corners").assertExists()
        assertEquals(false, workspace.typing, "the field gives the keyboard back")
        view.select(Selection.Empty)
        waitForIdle()
        onNodeWithTag(GROUP_NAME).assertDoesNotExist()
    }
}
