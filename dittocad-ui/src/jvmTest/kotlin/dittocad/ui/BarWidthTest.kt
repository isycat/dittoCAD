package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/** Every docked bar keeps to the window however narrow, and what does not fit is under More, not lost. */
@OptIn(ExperimentalTestApi::class)
class BarWidthTest {
    @Test
    fun aSketchsBarInANarrowWindowKeepsToItAndPutsWhatIsBeyondUnderMore() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { Box(Modifier.size(NARROW.dp, TALL.dp)) { DittoScreen(workspace) } }
        session.newSketch()
        waitForIdle()
        val window = onNodeWithTag(APP_ROOT).fetchSemanticsNode().boundsInRoot
        val tools = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(SKETCH_BAR))).fetchSemanticsNodes().map { it.boundsInRoot }
        assertTrue(tools.all { it.left >= window.left && it.right <= window.right }, "the tools $tools keep to the window $window")
        onNode(hasContentDescription("More") and hasAnyAncestor(hasTestTag(SKETCH_BAR))).performClick()
        waitForIdle()
        onNodeWithText("Finish").assertExists()
    }

    private companion object {
        const val NARROW = 480
        const val TALL = 600
    }
}
