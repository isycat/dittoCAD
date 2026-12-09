package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.isycat.compose.ui.TitleBarTags
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The + after the tabs opens a new empty document in front, from the start page and from a part alike, and never the start page. */
@OptIn(ExperimentalTestApi::class)
class NewTabButtonTest {
    @Test
    fun thePlusOpensANewEmptyDocumentInFront() = uiTest {
        val workspace = Workspace()
        setContent { App(workspace) }
        waitForIdle()
        assertEquals(Tab.Start, workspace.shown, "the start page shows first")
        onNodeWithTag(TitleBarTags.NEW_TAB).performClick()
        waitForIdle()
        val first = workspace.shown as? Tab.Part ?: error("the + showed ${workspace.shown}, not a new document")
        assertTrue(first.session.document.parts.all { it.features.isEmpty() && it.elements.isEmpty() }, "an empty document")
        onNodeWithTag(TitleBarTags.NEW_TAB).performClick()
        waitForIdle()
        val second = workspace.shown as? Tab.Part ?: error("the + from a part showed ${workspace.shown}")
        assertTrue(second.session !== first.session, "another new document, not the one open")
        assertEquals(2, workspace.tabs.count { it is Tab.Part })
    }
}
