package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A document being opened says so in the middle of the window from its first frame until its model is made (owner
 * report 386: a large file sat on a dark window that looked broken): its name, and what it is doing.
 */
@OptIn(ExperimentalTestApi::class)
class OpeningShownTest {
    // The first evaluation, held until the test lets it run, as a large file's is for seconds.
    private val waiting = ArrayDeque<() -> Unit>()
    private val slow = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
    }

    @Test
    fun aDocumentBeingMadeShowsItsNameAndStageUntilItsModelIsMade() = uiTest {
        val session = Session(SampleModel.document(), SampleModel.TITLE, evaluations = slow)
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        onNodeWithTag(OPENING_BAR).assertExists()
        assertTrue(
            onAllNodes(hasTestTag(OPENING_BAR) and hasText(SampleModel.TITLE, substring = true), useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty().not() ||
                onAllNodes(hasText(SampleModel.TITLE), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
        )
        assertTrue(onAllNodes(hasText("Making volumes"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "what it is doing")
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        waitForIdle()
        onNodeWithTag(OPENING_BAR).assertDoesNotExist()
    }
}
