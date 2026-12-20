package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.BodyId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression case 593: a raw "Index 1 out of bounds for length 1" dialog after dragging a hole's radius past the block's
 * edge. The failures' overlay now lays out what it composed, whatever changed since; and any fault nothing caught is
 * logged, takes back what was under way, and says what and where in the tab's notice, never as a bare dialog.
 */
@OptIn(ExperimentalTestApi::class)
class FaultsTest {
    @Test
    fun aFaultTakesBackTheToolOpenAndSaysWhatAndWhere() {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(sample)
        val before = sample.document
        sample.view.select(Selection.Body(BodyId("F1")))
        sample.openMove(ToolHandle.MOVE)
        workspace.caught(IndexOutOfBoundsException("Index 1 out of bounds for length 1"))
        assertNull(sample.openTool(), "the move under way is taken back")
        assertEquals(before, sample.document, "the document as it was")
        val notice = workspace.notices.of(workspace.shown)
        assertTrue(notice?.failed == true && "Index 1 out of bounds" in notice.text, "the tab says what failed: $notice")
    }

    @Test
    fun aHoleGrownPastTheBlocksEdgeFrameByFrameNeverFails() = uiTest {
        val sample = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        // The hole picked, so its failures open their cards beside their markers as it grows past the block's side.
        sample.view.select(Selection.Feature(sample.part.features.single { it.name == "through hole" }.id))
        mainClock.autoAdvance = false
        (8..30).forEach { radius ->
            sample.setParameter("hole", "$radius mm")
            mainClock.advanceTimeByFrame()
        }
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(null, workspace.notices.of(workspace.shown), "no fault on the way")
    }
}
