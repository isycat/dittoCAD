package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Volumes and elements moved into an element by carrying their rows in the elements panel: the bracket's into its boss. */
@OptIn(ExperimentalTestApi::class)
class MovingIntoElementsTest {
    private val boss = ElementId("E1")
    private val slots = FeatureId("F4")
    private val bracket = Session(BracketModel.document(), BracketModel.TITLE)
    private val workspace = Workspace(bracket)

    @Test
    fun aVolumeOrAnElementGoesIntoAnElementButNeverIntoItselfOrWhereItIs() {
        val part = bracket.part
        assertEquals(boss, part.movingInto(Selection.Feature(slots), boss)?.feature(slots)?.element)
        assertNull(part.movingInto(Selection.Feature(FeatureId("F3")), boss), "the bore is in the boss already")
        val (two, inner) = part.addingElement("inner")
        val nested = checkNotNull(two.movingInto(Selection.Element(inner), boss))
        assertEquals(boss, nested.element(inner).parent)
        assertNull(nested.movingInto(Selection.Element(boss), inner), "the boss can't go inside what is inside it")
        assertNull(nested.movingInto(Selection.Element(boss), boss), "nor inside itself")
        assertNull(nested.movingInto(Selection.Element(inner), boss), "the inner element is in the boss already")
        assertNull(checkNotNull(nested.movingInto(Selection.Element(inner), null)).element(inner).parent, "back to the part's own level")
        assertNull(part.movingInto(Selection.Empty, boss))
    }

    @Test
    fun undoNamesEachMove() {
        bracket.change(checkNotNull(bracket.part.movingInto(Selection.Feature(slots), boss)))
        assertEquals("Move slots into boss", bracket.undoSteps.first())
        bracket.change(checkNotNull(bracket.part.movingInto(Selection.Feature(slots), null)))
        assertEquals("Move slots out of boss", bracket.undoSteps.first())
        val (two, inner) = bracket.part.addingElement("inner")
        bracket.change(two)
        bracket.change(checkNotNull(bracket.part.movingInto(Selection.Element(inner), boss)))
        assertEquals("Move inner into boss", bracket.undoSteps.first())
    }

    @Test
    fun aVolumesRowCarriedOntoAnElementsRowGoesIntoItAndOntoThePartsRowBackOut() = runComposeUiTest {
        setContent { App(workspace) }
        val slotsRow = onNode(hasTestTag(VOLUME_ROW) and hasText("slots", substring = true))
        carry(slotsRow, onNode(hasTestTag(ELEMENT_ROW) and hasText("boss", substring = true)))
        assertEquals(boss, bracket.part.feature(slots).element, "the slots are the boss's now")
        assertEquals(Selection.Feature(slots), bracket.view.selection, "and stay picked where they went")
        assertEquals("Move slots into boss", bracket.undoSteps.first())
        carry(onNode(hasTestTag(VOLUME_ROW) and hasText("slots", substring = true)), onNode(hasTestTag(PART_ROW)))
        assertNull(bracket.part.feature(slots).element, "carried onto the part, back to its own level")
    }

    @Test
    fun aRowLetGoWhereNothingTakesItStaysAndAShortPullIsAClick() = runComposeUiTest {
        setContent { App(workspace) }
        val before = bracket.part
        val slotsRow = onNode(hasTestTag(VOLUME_ROW) and hasText("slots", substring = true))
        // Onto its own row's place, a volume of the part already: nothing moves.
        carry(slotsRow, onNode(hasTestTag(VOLUME_ROW) and hasText("plate", substring = true)))
        assertEquals(before, bracket.part)
        slotsRow.performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(0f, 2f))
            release()
        }
        assertEquals(before, bracket.part, "a pull inside the dead zone moves nothing")
        assertEquals(Selection.Feature(slots), bracket.view.selection, "it is a click, and picks the row")
    }

    @Test
    fun whatIsInAnElementStandsRightOfItAndWhatComesAfterItLinesUpWithIt() = runComposeUiTest {
        setContent { App(workspace) }
        onNodeWithContentDescription("Unfold").performClick()
        fun left(text: String) = onAllNodesWithText(text, useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot.left
        assertTrue(left("disc") > left("boss"), "the boss's disc stands right of the boss")
        assertEquals(left("boss"), left("plate"), 0.5f, "the part's plate, after the boss, lines up with it")
        assertEquals(left("plate"), left("slots"), 0.5f)
        assertTrue(left("boss") - left("Part 1") < left("disc") - left("Part 1"), "the first element is not set further in than its own")
    }

    @Test
    fun noRowMovesWhenTheListGainsAnElementOrAnElementComesToHoldSomething() = runComposeUiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        setContent { App(Workspace(sample)) }
        fun left(tag: String, text: String) =
            onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left
        val rows = listOf(PART_ROW to "Part 1", VOLUME_ROW to "plate", VOLUME_ROW to "block", VOLUME_ROW to "through hole")
        val before = rows.associateWith { (tag, text) -> left(tag, text) }
        val (withElement, group) = sample.part.addingElement("group")
        sample.change(withElement)
        waitForIdle()
        before.forEach { (row, at) -> assertEquals(at, left(row.first, row.second), 0.5f, "${row.second} stays put beside an element") }
        assertEquals(left(VOLUME_ROW, "plate"), left(ELEMENT_ROW, "group"), 0.5f, "the element stands as any row at its level")
        val block = sample.part.features.single { it.name == "block" }.id
        sample.change(checkNotNull(sample.part.movingInto(Selection.Feature(block), group)))
        onNodeWithContentDescription("Unfold").performClick()
        waitForIdle()
        (before - (VOLUME_ROW to "block")).forEach { (row, at) ->
            assertEquals(at, left(row.first, row.second), 0.5f, "${row.second} stays put as the element comes to hold the block")
        }
        assertEquals(left(VOLUME_ROW, "plate"), left(ELEMENT_ROW, "group"), 0.5f)
        assertTrue(left(VOLUME_ROW, "block") > left(ELEMENT_ROW, "group"), "what it holds stands right of it")
    }

    /** Presses [from], carries it onto the middle of [onto] in a few steps, and lets go. */
    private fun ComposeUiTest.carry(from: SemanticsNodeInteraction, onto: SemanticsNodeInteraction) {
        val start = from.fetchSemanticsNode().boundsInRoot
        val end = onto.fetchSemanticsNode().boundsInRoot
        from.performMouseInput {
            moveTo(center)
            press()
            val step = (end.center - start.center) / STEPS.toFloat()
            repeat(STEPS) { moveBy(step) }
            release()
        }
        waitForIdle()
    }

    private companion object {
        const val STEPS = 6
    }
}
