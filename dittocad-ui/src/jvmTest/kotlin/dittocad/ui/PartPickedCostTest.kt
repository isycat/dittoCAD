package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.PartId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A part picked whole while the document is looked at whole: the volumes it stands for are found once for it, however
 * often the action bar's commands ask whether Move carries it. Each ask made every face of the part a volume's name
 * anew, and a part of the RC buggy clicked froze the window (2026-11-19). Counted, never timed.
 */
@OptIn(ExperimentalTestApi::class)
class PartPickedCostTest {
    @Test
    fun aPartPickedWholeHasItsVolumesFoundOnceHoweverOftenMoveIsAskedAfter() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        session.view.enterPart(null)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val before = session.view.highlighted.bodiesMade
        session.view.select(Selection.Part(PartId("P1")))
        repeat(FRAMES) {
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        repeat(ASKS) {
            session.movesPicked()
            session.canScale()
        }
        val made = session.view.highlighted.bodiesMade - before
        assertTrue(made <= 1, "the picked part's volumes were found $made times")
        assertEquals(made, session.view.highlighted.bodiesMade - before)
    }

    private companion object {
        const val FRAMES = 10
        const val ASKS = 20
    }
}
