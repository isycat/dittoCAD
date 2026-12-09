package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * A notice only tells: a drag begun on it, but for its buttons, turns the view under it, and however much it says it
 * stays a compact line or two (Support Wabeco, 2026-11-25: a notice of a file's every blend stood 1100 pixels tall over
 * the model and took the drag that should have turned it).
 */
@OptIn(ExperimentalTestApi::class)
class NoticePassThroughTest {
    @Test
    fun aDragBegunOnANoticeTurnsTheViewUnderIt() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        val blends = (1..83).map { "blend $it of the file, between faces ${it * 7} and ${it * 7 + 1}" }
        val long = "Not made as Fillets: " + blends.joinToString(", ")
        workspace.notices.notify(workspace.shown, Notice(long, failed = false))
        waitForIdle()
        val notice = onNodeWithTag(NOTICE).fetchSemanticsNode().boundsInRoot
        assertTrue(notice.height <= LINES_HIGH * density.density, "a compact notice, not ${notice.height} pixels tall")
        val before = session.view.camera
        onNodeWithTag(NOTICE).performMouseInput {
            // On its words, away from its close button at the end.
            moveTo(Offset(width * 0.2f, height / 2f))
            press()
            repeat(DRAG_STEPS) { moveBy(Offset(DRAG_STEP, 0f)) }
            release()
        }
        waitForIdle()
        assertNotEquals(before, session.view.camera, "the view under the notice turned")
    }

    private companion object {
        // Two lines of words and the notice's padding, in dp.
        const val LINES_HIGH = 64f
        const val DRAG_STEPS = 10
        const val DRAG_STEP = 8f
    }
}
