package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * However much a notice says, it stays a compact line or two (Support Wabeco, 2026-11-25: a notice of a file's every
 * blend stood 1100 pixels tall over the model).
 */
@OptIn(ExperimentalTestApi::class)
class NoticeHeightTest {
    @Test
    fun aNoticeHoweverLongStaysCompact() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        val blends = (1..83).map { "blend $it of the file, between faces ${it * 7} and ${it * 7 + 1}" }
        val long = "Not made as Fillets: " + blends.joinToString(", ")
        workspace.notices.notify(workspace.shown, Notice(long, failed = false))
        waitForIdle()
        val notice = onNodeWithTag(NOTICE).fetchSemanticsNode().boundsInRoot
        assertTrue(notice.height <= LINES_HIGH * density.density, "a compact notice, not ${notice.height} pixels tall")
    }

    private companion object {
        // Three lines of words and the notice's padding, in dp.
        const val LINES_HIGH = 72f
    }
}
