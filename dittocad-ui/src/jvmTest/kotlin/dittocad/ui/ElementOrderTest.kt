package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Elements and volumes in the elements panel as any list's items: dragged to reorder, which sets their priority, in and
 * out of elements; renamed in place; an element with a priority of its own (owner reports 208 to 213).
 */
@OptIn(ExperimentalTestApi::class)
class ElementOrderTest {
    private val boss = ElementId("E1")

    private fun ComposeUiTest.row(tag: String, name: String) = onNode(hasTestTag(tag) and hasText(name, substring = false))

    /** Carries [from]'s row to [onto]'s, near its top where [top], else near its bottom, and lets go. */
    private fun ComposeUiTest.carry(from: SemanticsNodeInteraction, onto: SemanticsNodeInteraction, top: Boolean) {
        val start = from.fetchSemanticsNode().boundsInRoot.center
        val target = onto.fetchSemanticsNode().boundsInRoot
        val end = Offset(target.center.x, if (top) target.top + target.height * EDGE else target.bottom - target.height * EDGE)
        from.performMouseInput {
            moveTo(center)
            press()
            repeat(STEPS) { moveBy((end - start) / STEPS.toFloat()) }
            release()
        }
        waitForIdle()
    }

    @Test
    fun aVolumeDraggedAboveAnotherAppliesBeforeItAndUndoNamesTheReorder() = uiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        val names = { sample.listed(null).map { item -> sample.part.features.single { it.id == (item as Selection.Feature).id }.name } }
        assertEquals(listOf("plate", "block", "through hole"), names())
        carry(row(VOLUME_ROW, "through hole"), row(VOLUME_ROW, "block"), top = true)
        assertEquals(listOf("plate", "through hole", "block"), names(), "it stands where it was let go")
        val priorities = listOf("plate", "through hole", "block").map { n -> sample.part.features.single { it.name == n }.priority }
        assertEquals(listOf(0, 1, 2), priorities, "each given the priority of its place")
        // Two neighbours swapped are named both, as either could have been dragged.
        assertEquals("Reorder block and through hole", sample.undoSteps.first())
        val steps = sample.undoSteps.size
        carry(row(VOLUME_ROW, "plate"), row(VOLUME_ROW, "plate"), top = false)
        assertEquals(steps, sample.undoSteps.size, "let go where it stands, nothing changes")
    }

    @Test
    fun aVolumeDraggedOutOfAnElementBetweenTheRowsAfterItGoesToThatLevelAndTheEmptiedElementStays() = uiTest {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        Workspace(bracket).let { made -> setContent { DittoScreen(made) } }
        onNodeWithContentDescription("Unfold").performClick()
        carry(row(VOLUME_ROW, "bore"), row(VOLUME_ROW, "slots"), top = false)
        assertNull(bracket.part.feature(FeatureId("F3")).element, "the bore is the part's own now")
        val listed = bracket.listed(null)
        val (slots, bore) = listOf("F4", "F3").map { listed.indexOf(Selection.Feature(FeatureId(it))) }
        assertEquals(slots + 1, bore, "after the slots")
        carry(row(VOLUME_ROW, "disc"), row(VOLUME_ROW, "plate"), top = true)
        assertTrue(bracket.part.features.none { it.element == boss }, "the boss is empty")
        assertTrue(bracket.part.elements.any { it.id == boss }, "and still there, to fill again")
        assertEquals("Move disc out of boss", bracket.undoSteps.first())
    }

    @Test
    fun anElementHasAPriorityAsAVolumeDoesSetByDraggingItsRowAndNoInspectorFieldShowsIt() = uiTest {
        val bracket = Session(BracketModel.document(), BracketModel.TITLE)
        Workspace(bracket).let { made -> setContent { DittoScreen(made) } }
        assertEquals(Selection.Element(boss), bracket.listed(null).first(), "taken in first, as ever")
        bracket.view.select(Selection.Element(boss))
        waitForIdle()
        onNodeWithText("Priority").assertDoesNotExist()
        bracket.view.select(Selection.Feature(bracket.part.features.first().id))
        waitForIdle()
        onNodeWithText("Priority").assertDoesNotExist()
        bracket.view.select(Selection.Element(boss))
        waitForIdle()
        carry(row(ELEMENT_ROW, "boss"), row(VOLUME_ROW, "slots"), top = false)
        assertEquals(Selection.Element(boss), bracket.listed(null).last(), "after the plate and the slots")
        carry(row(ELEMENT_ROW, "boss"), row(VOLUME_ROW, "plate"), top = true)
        assertEquals(Selection.Element(boss), bracket.listed(null).first(), "dragged back above the plate")
    }

    @Test
    fun aNewElementIsNumberedFoldedSelectedAndNamedInPlace() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val sample = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(Commands.NEW_ELEMENT))
        waitForIdle()
        val made = sample.part.elements.single()
        assertEquals("element 1", made.name)
        assertEquals(Selection.Element(made.id), sample.view.selection)
        assertNull(sample.view.editing, "it is not opened: it stands beside what was there")
        onNodeWithTag(ROW_RENAME).performTextInput("bosses")
        onNodeWithTag(ROW_RENAME).performKeyInput { pressKey(Key.Enter) }
        assertEquals("bosses", sample.part.element(made.id).name, "what is typed replaces the name, all selected")
        assertTrue(workspace.runCommand(Commands.NEW_ELEMENT))
        waitForIdle()
        onNodeWithTag(ROW_RENAME).performKeyInput { pressKey(Key.Escape) }
        assertEquals(listOf("bosses", "element 1"), sample.part.elements.map { it.name }, "the next free number")
    }

    @Test
    fun f2OrASlowSecondClickRenamesARowInPlaceAndEscapeKeepsTheName() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val sample = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        sample.view.select(Selection.Feature(FeatureId("F1")))
        waitForIdle()
        assertTrue(workspace.runKeys("F2"))
        waitForIdle()
        onNodeWithTag(ROW_RENAME).performTextInput("base")
        onNodeWithTag(ROW_RENAME).performKeyInput { pressKey(Key.Enter) }
        assertEquals("base", sample.part.feature(FeatureId("F1")).name)
        val block = row(VOLUME_ROW, "block")
        block.performMouseInput { click() }
        mainClock.advanceTimeBy(SLOW)
        block.performMouseInput { click() }
        mainClock.advanceTimeBy(SLOW)
        waitForIdle()
        assertEquals(Selection.Feature(FeatureId("F2")), sample.view.renaming, "a slow second click renames")
        onNodeWithTag(ROW_RENAME).performKeyInput { pressKey(Key.Escape) }
        assertEquals("block", sample.part.feature(FeatureId("F2")).name)
        assertNull(sample.view.renaming)
    }

    @Test
    fun aNameFieldSelectsWhatItHoldsWhenFocusedSoTypingReplacesIt() = uiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        sample.view.select(Selection.Feature(FeatureId("F1")))
        waitForIdle()
        val name = onNode(hasSetTextAction() and hasText("plate") and hasAnyAncestor(hasTestTag("$PANEL:${Panel.INSPECTOR.title}")))
        name.performClick()
        name.performTextInput("base")
        val typed = onNode(hasSetTextAction() and hasText("base") and hasAnyAncestor(hasTestTag("$PANEL:${Panel.INSPECTOR.title}")))
        typed.performKeyInput { pressKey(Key.Enter) }
        assertEquals("base", sample.part.feature(FeatureId("F1")).name, "typing replaced the whole name")
    }

    @Test
    fun replacingANameInTheFieldStillWorks() = uiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        Workspace(sample).let { made -> setContent { DittoScreen(made) } }
        sample.view.select(Selection.Feature(FeatureId("F2")))
        waitForIdle()
        val name = onNode(hasSetTextAction() and hasText("block") and hasAnyAncestor(hasTestTag("$PANEL:${Panel.INSPECTOR.title}")))
        name.performTextReplacement("cube")
        onNode(hasSetTextAction() and hasText("cube")).performKeyInput { pressKey(Key.Enter) }
        assertEquals("cube", sample.part.feature(FeatureId("F2")).name)
    }

    @Test
    fun everyRowHasItsHideButtonFromTheMomentItIsMadeAndTheHideKeyLeavesTheSelectionAlike() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val sample = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(Commands.NEW_ELEMENT))
        waitForIdle()
        onNodeWithTag(ROW_RENAME).performKeyInput { pressKey(Key.Escape) }
        val eye = hasContentDescription("Hide") or hasContentDescription("Show")
        onAllNodes(eye and hasAnyAncestor(hasTestTag(ELEMENT_ROW))).assertCountEquals(1)
        onAllNodes(eye and hasAnyAncestor(hasTestTag(VOLUME_ROW))).assertCountEquals(sample.part.features.size)
        // One of the part's volumes hidden: the key hides the rest, then shows them all.
        sample.view.setHidden(Showing(setOf(BodyId("F1"))), true)
        sample.view.select(Selection.Part(sample.active))
        val part = sample.view.shownBy(sample.view.selection)
        assertTrue(workspace.runCommand(Commands.HIDE))
        assertTrue(sample.view.isHidden(part), "any shown, all hide")
        assertEquals(Selection.Part(sample.active), sample.view.selection, "and the part stays picked")
        assertTrue(workspace.runCommand(Commands.HIDE))
        assertTrue(sample.view.hidden.isEmpty(), "all hidden, all show")
    }

    private companion object {
        const val STEPS = 6
        const val EDGE = 0.15f
        const val SLOW = 700L
    }
}
