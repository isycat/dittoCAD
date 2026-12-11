package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file being read has a tab of its own in the host's window, in front, from the moment it is asked for: its document
 * takes that tab's place once read, and has a tab in the host whichever tab was brought forward meanwhile.
 */
@OptIn(ExperimentalTestApi::class)
class HostReadingTabTest {
    @Test
    fun aFileBeingReadHasItsOwnTabInFrontAndItsDocumentTakesItsPlace() = uiTest {
        // Named outside what shows a file being opened, which names it too.
        fun hostTab(name: String) =
            onAllNodes(hasText(name) and !hasAnyAncestor(hasTestTag(OPENING_BAR))).fetchSemanticsNodes().isNotEmpty()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), RunPreferences(), DesktopFiles())
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val reading = runOnIdle { workspace.openReading("bracket") }
        waitForIdle()
        assertEquals<Tab>(reading, workspace.shown, "the tab of the file being read stays in front")
        assertTrue(hostTab("bracket"), "the host shows a tab for the file being read")
        // The user brings another tab forward while the file is read.
        runOnIdle { workspace.open(Tab.Part(workspace.documents.first())) }
        waitForIdle()
        val chosen = workspace.shown
        val read = Session(Part(), "bracket")
        runOnIdle { workspace.replace(reading, Tab.Part(read)) }
        waitForIdle()
        assertTrue(hostTab("bracket"), "the document read has a tab in the host where its reading's was")
        assertEquals(chosen, workspace.shown, "and the tab brought forward meanwhile stays in front")
    }
}
