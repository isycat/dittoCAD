package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/** Every docked bar keeps to the window however narrow, and what does not fit is scrolled to, not lost. */
@OptIn(ExperimentalTestApi::class)
class BarWidthTest {
    @Test
    fun aSketchsBarInANarrowWindowKeepsToItAndScrollsToWhatIsBeyond() = runComposeUiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        val session = checkNotNull(workspace.front)
        setContent { Box(Modifier.size(NARROW.dp, TALL.dp)) { App(workspace) } }
        session.newSketch()
        waitForIdle()
        val bar = onNodeWithTag(SKETCH_BAR).fetchSemanticsNode().boundsInRoot
        val window = onNodeWithTag(APP_ROOT).fetchSemanticsNode().boundsInRoot
        assertTrue(bar.left >= window.left && bar.right <= window.right, "the bar $bar keeps to the window $window")
        onNodeWithContentDescription("Scroll right").assertExists()
        onNodeWithContentDescription("Scroll right").performClick()
        waitForIdle()
        onNodeWithContentDescription("Scroll left").assertExists()
    }

    private companion object {
        const val NARROW = 480
        const val TALL = 600
    }
}
