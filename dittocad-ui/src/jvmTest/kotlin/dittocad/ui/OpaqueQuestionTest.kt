package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** A question over the whole window is opaque; only what floats over the model is see-through (owner report 332). */
@OptIn(ExperimentalTestApi::class)
class OpaqueQuestionTest {
    @Test
    fun theQuitQuestionIsDrawnInItsOwnOpaqueColour() = runComposeUiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { App(workspace) }
        workspace.quitting = true
        waitForIdle()
        val card = onNodeWithTag(CONFIRMATION).captureToImage().toPixelMap()
        // In the padding under the answers, clear of the rounded corners and of anything written.
        val shown = card[card.width / 4, card.height - 3]
        val opaque = DittoColorScheme.surfaceContainerHigh
        assertTrue(shown.near(opaque), "the question shows $shown, its own colour is $opaque")
    }

    private fun Color.near(other: Color) =
        abs(red - other.red) < CLOSE && abs(green - other.green) < CLOSE && abs(blue - other.blue) < CLOSE && alpha == 1f

    private companion object {
        const val CLOSE = 2f / 255
    }
}
