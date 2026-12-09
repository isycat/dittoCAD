package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The elements panel of a part of many volumes costs what the rows in view cost, not what the part lists (counted,
 * never timed): only they are composed, an edit of a row out of view composes none, and what goes by the rows as they
 * are listed, the arrow keys, a Shift-click's range and renaming in place, goes by all of them, in view or not.
 */
@OptIn(ExperimentalTestApi::class)
class LongListTest {
    private val block = ProfileDefinition.Rectangle("20 mm", "20 mm")

    /** [COUNT] blocks in a row, far more than the panel has room for, and their ids. */
    private fun blocks(): Pair<Session, List<FeatureId>> {
        var part = Part()
        val ids = (0 until COUNT).map { i ->
            val (next, id) = part.adding("block $i", ExtrudeFeature(block, "10 mm", origin = listOf("${i * 30} mm", "0 mm", "0 mm")))
            part = next
            id
        }
        return Session(part, "blocks") to ids
    }

    private fun Session.taller(id: FeatureId, height: Int) =
        update(id) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "$height mm")) }

    @Test
    fun onlyTheRowsInViewAreComposedAndAnEditOutOfViewComposesNone() = uiTest {
        val (session, ids) = blocks()
        PanelWork.by.clear()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val inView = onAllNodesWithTag(VOLUME_ROW).fetchSemanticsNodes().size
        assertTrue(inView in 1 until COUNT / 2, "$inView of $COUNT rows are there")
        assertTrue((PanelWork.by["VolumeRow"] ?: 0) < COUNT, "rows composed to show the list: ${PanelWork.by}")
        PanelWork.by.clear()
        repeat(STEPS) { step ->
            session.taller(ids.last(), 11 + step)
            waitForIdle()
        }
        listOf("VolumeRow", "TreeRow", "PartRow", "ElementsContent").forEach {
            assertEquals(null, PanelWork.by[it], "$it composed for an edit of a row out of view: ${PanelWork.by}")
        }
        // An edit of a row in view composes that row where it changes what the row says, as a name does; a height, which
        // no row shows, composes none.
        repeat(STEPS) { step ->
            session.taller(ids.first(), 11 + step)
            waitForIdle()
        }
        assertEquals(null, PanelWork.by["VolumeRow"], "rows composed for a height: ${PanelWork.by}")
        repeat(STEPS) { step ->
            session.update(ids.first()) { it.copy(name = "renamed $step") }
            waitForIdle()
        }
        assertEquals(STEPS, PanelWork.by["VolumeRow"], "rows composed: ${PanelWork.by}")
        assertEquals(null, PanelWork.by["ElementsContent"], "the list itself: ${PanelWork.by}")
    }

    @Test
    fun theArrowKeysAndAShiftClickGoByRowsOutOfViewAndTheRowSteppedToIsBroughtIntoView() = uiTest {
        val (session, ids) = blocks()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        fun row(index: Int) = onNode(hasTestTag(VOLUME_ROW) and hasText("block $index"))
        row(COUNT - 1).assertDoesNotExist()
        session.view.select(Selection.Feature(ids.first()))
        session.view.shownRows.anchor = Selection.Feature(ids.first())
        waitForIdle()
        repeat(COUNT - 1) {
            session.stepRow(1)
            waitForIdle()
        }
        assertEquals(Selection.Feature(ids.last()), session.view.selection, "stepped down to the last row")
        row(COUNT - 1).assertIsDisplayed()
        row(0).assertDoesNotExist()
        assertEquals(null, session.rowStep(1), "nothing below the last")
        // A Shift-click's range runs from the row clicked first, now out of view, to the one clicked.
        session.view.shownRows.anchor = Selection.Feature(ids.first())
        session.pickRowsTo(Selection.Feature(ids.last()), keeping = false)
        assertEquals(ids.map(Selection::Feature), session.view.selection.rows)
    }

    @Test
    fun aRowToRenameOutOfViewIsBroughtIntoViewToRenameIn() = uiTest {
        val (session, ids) = blocks()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag(ROW_RENAME).assertDoesNotExist()
        session.view.renaming = Selection.Feature(ids.last())
        waitForIdle()
        onNodeWithTag(ROW_RENAME).assertIsDisplayed()
    }

    @Test
    fun theListStaysWhereItIsScrolledToWhenRowsAboveTheOnePickedChange() = uiTest {
        val (session, ids) = blocks()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        session.view.select(Selection.Feature(ids[COUNT / 2]))
        waitForIdle()
        onNode(hasTestTag(VOLUME_ROW) and hasText("block ${COUNT / 2}")).assertIsDisplayed()
        onNodeWithTag(ELEMENTS_LIST).performScrollToIndex(COUNT)
        waitForIdle()
        onNode(hasTestTag(VOLUME_ROW) and hasText("block ${COUNT - 1}")).assertIsDisplayed()
        // The first row gone, the row picked stands a place higher: the list does not go back to it.
        session.delete(ids.first())
        waitForIdle()
        onNode(hasTestTag(VOLUME_ROW) and hasText("block ${COUNT - 1}")).assertIsDisplayed()
        assertEquals(Selection.Feature(ids[COUNT / 2]), session.view.selection)
    }

    private companion object {
        const val COUNT = 120
        const val STEPS = 5
    }
}
