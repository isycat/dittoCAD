package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A notice belongs to its tab, floats without moving anything, and goes when dismissed or its tab closes. */
@OptIn(ExperimentalTestApi::class)
class NoticesTest {
    @Test
    fun aNoticeFloatsInItsOwnTabOnlyMovesNothingAndGoesWithItsTab() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val part = workspace.shown
        setContent { DittoScreen(workspace) }
        val view = onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot
        workspace.notices.notify(workspace.shown, Notice("The document in the file was set aside", failed = false))
        waitForIdle()
        onNodeWithTag(NOTICE).assertExists()
        assertEquals(view, onNodeWithContentDescription("model view").fetchSemanticsNode().boundsInRoot, "nothing moved for it")
        workspace.openStart()
        waitForIdle()
        onNodeWithTag(NOTICE).assertDoesNotExist()
        workspace.notices.notify(workspace.shown, Notice("lid.dittocad is not there any more", failed = true))
        waitForIdle()
        onNodeWithTag(NOTICE).assertExists()
        workspace.show(part)
        waitForIdle()
        onNodeWithTag(NOTICE).assertExists()
        onNode(hasContentDescription("Close") and hasAnyAncestor(hasTestTag(NOTICE))).performClick()
        waitForIdle()
        onNodeWithTag(NOTICE).assertDoesNotExist()
        assertNull(workspace.notices.of(part))
        assertEquals(true, workspace.notices.of(Tab.Start)?.failed, "the start page's still there")
        workspace.notices.notify(part, Notice("lid.dittocad was saved", failed = false))
        workspace.close(part)
        assertNull(workspace.notices.of(part), "gone with its tab")
    }
}
