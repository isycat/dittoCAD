package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The elements panel of a part of a thousand volumes, as a large import or a long feature list makes it, costs what the
 * rows in view and the change made cost, never what the part lists (counted, never timed): picking a row lists nothing
 * anew, an edit lists each level once, scrolling composes the rows that come into view, and opening or folding an
 * element of hundreds composes no more than the panel shows.
 */
@OptIn(ExperimentalTestApi::class)
class ListAtScaleTest {
    private val block = ProfileDefinition.Rectangle("20 mm", "20 mm")

    /** [COUNT] blocks, the first [INSIDE] of them in an element of their own, and their ids. */
    private fun blocks(): Triple<Session, List<FeatureId>, ElementId> {
        val (start, element) = Part().addingElement("group")
        var part = start
        val ids = (0 until COUNT).map { i ->
            val at = listOf("${(i % ROW) * 30} mm", "${(i / ROW) * 30} mm", "0 mm")
            val (next, id) = part.adding("block $i", ExtrudeFeature(block, "10 mm", origin = at), element = element.takeIf { i < INSIDE })
            part = next
            id
        }
        return Triple(Session(part, "blocks"), ids, element)
    }

    private fun uiTestOfBlocks(test: androidx.compose.ui.test.ComposeUiTest.(Session, List<FeatureId>, ElementId) -> Unit) = uiTest {
        val (session, ids, element) = blocks()
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        repeat(3) { mainClock.advanceTimeByFrame() }
        waitForIdle()
        test(session, ids, element)
    }

    @Test
    fun pickingRowsListsNothingAnew() = uiTestOfBlocks { session, ids, _ ->
        session.view.select(Selection.Feature(ids[INSIDE]))
        waitForIdle()
        val listed = session.listings.work.count
        PanelWork.by.clear()
        repeat(PICKS) { pick ->
            session.view.select(Selection.Feature(ids[INSIDE + pick]))
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        assertEquals(null, PanelWork.by[LISTED], "the rows were listed again for a pick: ${PanelWork.by}")
        assertEquals(listed, session.listings.work.count, "a level's order was worked out again for a pick")
        // The row left and the row picked, and the few beside them in view whose marks change; never the rows in view.
        assertTrue((PanelWork.by["VolumeRow"] ?: 0) <= PICKS * ROWS_A_PICK, "rows composed: ${PanelWork.by}")
    }

    @Test
    fun pickingFacesListsNothingAnew() = uiTestOfBlocks { session, _, _ ->
        val faces = session.scene.faces.take(PICKS + 1)
        session.view.select(faces[0])
        waitForIdle()
        PanelWork.by.clear()
        faces.drop(1).forEach { face ->
            session.view.select(face)
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        assertEquals(null, PanelWork.by[LISTED], "the rows were listed again for a face picked: ${PanelWork.by}")
    }

    @Test
    fun anEditListsEachLevelOnce() = uiTestOfBlocks { session, ids, _ ->
        session.view.select(Selection.Feature(ids.last()))
        waitForIdle()
        PanelWork.by.clear()
        val listed = session.listings.work.count
        repeat(EDITS) { step ->
            session.update(ids.last()) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "${11 + step} mm")) }
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        assertEquals(EDITS, PanelWork.by[LISTED], "rows listed: ${PanelWork.by}")
        // The part's own level, and the level of the row picked as Move up and Move down ask after it.
        assertTrue(session.listings.work.count - listed <= EDITS * 2L, "levels listed: ${session.listings.work.count - listed}")
    }

    @Test
    fun scrollingComposesTheRowsThatComeIntoView() = uiTestOfBlocks { session, _, _ ->
        PanelWork.by.clear()
        repeat(SCROLLS) { step ->
            onNodeWithTag(ELEMENTS_LIST).performScrollToIndex((step + 1) * SCROLL_STEP)
            waitForIdle()
        }
        assertEquals(null, PanelWork.by[LISTED], "the rows were listed again for a scroll: ${PanelWork.by}")
        assertTrue((PanelWork.by["VolumeRow"] ?: 0) <= SCROLLS * IN_VIEW, "rows composed: ${PanelWork.by}")
        check(session.part.features.size == COUNT)
    }

    @Test
    fun openingAndFoldingAnElementOfHundredsComposesWhatThePanelShows() = uiTestOfBlocks { session, _, element ->
        check(session.part.elementsById.containsKey(element))
        PanelWork.by.clear()
        repeat(FOLDS) { fold ->
            // The element's own arrow: the part's row folds too.
            val arrow = androidx.compose.ui.test.hasContentDescription(if (fold % 2 == 0) "Unfold" else "Fold") and
                androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(ELEMENT_ROW))
            onNode(arrow, useUnmergedTree = true).performClick()
            waitForIdle()
        }
        assertTrue((PanelWork.by[LISTED] ?: 0) <= FOLDS * 2, "rows listed: ${PanelWork.by}")
        assertTrue((PanelWork.by["VolumeRow"] ?: 0) <= FOLDS * IN_VIEW, "rows composed: ${PanelWork.by}")
    }

    @Test
    fun carryingARowPastHundredsWeighsEachPlaceOnce() {
        val (session, ids, _) = blocks()
        val carried = ids[CARRIED]
        session.view.select(Selection.Feature(carried))
        val carry = RowCarry(session)
        val passed = (CARRIED - PASSED until CARRIED).map { ids[it] }
        passed.forEachIndexed { at, id -> carry.row(Selection.Feature(id), Rect(0f, at * ROW_TALL, ROW_WIDE, (at + 1) * ROW_TALL)) }
        carry.take(Selection.Feature(carried))
        val listed = session.listings.work.count
        val ordered = session.placings.worked
        // Up over each row, several moves of the pointer over each.
        (PASSED * ROW_TALL.toInt() downTo 0 step PULL).forEach { y ->
            carry.pull(Offset(0f, y - PASSED * ROW_TALL), Offset(ROW_WIDE / 2, y.toFloat()))
        }
        assertTrue(carry.over != null, "the row would go somewhere")
        assertTrue(session.listings.work.count - listed <= 1, "levels listed while carrying: ${session.listings.work.count - listed}")
        // Each half of each row passed is one place, weighed by a few orders of the level at most.
        val weighed = session.placings.worked - ordered
        assertTrue(weighed <= PASSED * 2 * ORDERS_A_PLACE, "orders worked out: $weighed for $PASSED rows passed")
    }

    private companion object {
        const val CARRIED = 700
        const val PASSED = 10
        const val ROW_TALL = 30f
        const val ROW_WIDE = 200f
        const val PULL = 3

        // The tries a place makes (alone at a few priorities, then shifted) and the fallback.
        const val ORDERS_A_PLACE = 7

        const val COUNT = 1000
        const val INSIDE = 400
        const val ROW = 40
        const val PICKS = 20
        const val EDITS = 5
        const val SCROLLS = 10
        const val SCROLL_STEP = 60
        const val FOLDS = 4

        // At most the rows the panel shows at once, a generous bound for any window the test opens.
        const val IN_VIEW = 40

        // The row left, the row picked, and a row each side whose marks may change.
        const val ROWS_A_PICK = 4
    }
}
