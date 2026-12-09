package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Coming back to a part from another tab makes nothing the pointer looks things up in again: what was made for the
 * scene is kept with the view while it is off the screen. Making it again took 49 to 81 ms of the window's thread on a
 * 58-body file each time its tab was shown (2026-11-13). Counted, not timed.
 */
@OptIn(ExperimentalTestApi::class)
class TabSwitchPicksTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)

    @Test
    fun showingThePartAgainMakesNoPickingStructures() = uiTest {
        val workspace = Workspace(sample)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val made = sample.view.picks.made
        assertTrue(made > 0, "the scene shown has its picking structures")
        val part = workspace.tabs.first { it is Tab.Part && it.session === sample }
        repeat(3) {
            workspace.show(Tab.Start)
            waitForIdle()
            workspace.show(part)
            waitForIdle()
        }
        assertEquals(made, sample.view.picks.made, "picking structures made after three switches away and back")
    }
}
