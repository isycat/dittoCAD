package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where a column that scrolls ends: at the very edge of what holds it, its content fading away to whatever is behind,
 * with nothing painted over it and no strip left under the arrow (owner, 2026-11-16).
 */
@OptIn(ExperimentalTestApi::class)
class ScrollEndTest {
    private fun ComposeUiTest.pixels(): PixelMap = onRoot().captureToImage().toPixelMap()

    private fun near(one: Color, other: Color) =
        abs(one.red - other.red) < CLOSE && abs(one.green - other.green) < CLOSE && abs(one.blue - other.blue) < CLOSE

    @Test
    fun contentWithMoreBelowFadesAwayToWhatIsBehindAndNothingIsPaintedOverIt() = uiTest {
        setContent { Scrolled() }
        waitForIdle()
        val shown = pixels()
        assertTrue(near(shown[SIDE, 0], CONTENT), "the top, with nothing above it, is not faded: ${shown[SIDE, 0]}")
        assertTrue(near(shown[SIDE, shown.height / 2], CONTENT), "the middle shows the content: ${shown[SIDE, shown.height / 2]}")
        assertTrue(near(shown[SIDE, shown.height - 1], BEHIND), "the last row shows what is behind: ${shown[SIDE, shown.height - 1]}")
        // Only the two colours, mixed: the fade is the content's own, not a third colour's.
        (0 until shown.height).forEach { y ->
            val at = shown[SIDE, y]
            assertTrue(at.blue < CLOSE && abs(at.red + at.green - 1f) < CLOSE, "row $y is $at")
        }
    }

    @Test
    fun scrolledToItsEndTheContentIsWholeAgainAndKeepsItsRoomAfterTheLastOfIt() = uiTest {
        val state = LazyListState()
        setContent { Scrolled(state) }
        waitForIdle()
        repeat(CLICKS_TO_END) {
            if (state.canScrollForward) onRoot().performMouseInput { click(Offset(centerX, height - ARROW.toPx())) }
            waitForIdle()
        }
        assertFalse(state.canScrollForward, "nothing more below")
        val shown = pixels()
        val foot = with(density) { FOOT.roundToPx() }
        assertTrue(near(shown[SIDE, shown.height - foot - 2], CONTENT), "the last of the content is whole")
        assertTrue(near(shown[SIDE, shown.height - 1], BEHIND), "the room after it shows what is behind")
        assertTrue(near(shown[SIDE, 0], BEHIND), "the top, with more above it now, is faded away")
    }

    private companion object {
        /** Unmixed colours, so a mix of the two is told from anything else: the content is red, behind it is green. */
        val CONTENT = Color.Red
        val BEHIND = Color.Green

        /** How far a channel may be off, of 1. */
        const val CLOSE = 0.04f

        /** A column of pixels clear of the arrow in the middle. */
        const val SIDE = 6

        /** The room the test's column keeps after its content. */
        val FOOT = 8.dp

        /** How far in from the end the arrow's middle is. */
        val ARROW = 14.dp

        /** More clicks than the test's content needs to reach its end. */
        const val CLICKS_TO_END = 6
    }

    @Composable
    private fun Scrolled(state: LazyListState = rememberLazyListState()) {
        Box(Modifier.size(WIDE, TALL).background(BEHIND)) {
            HintedLazyColumn(Modifier.fillMaxWidth(), state, after = FOOT) {
                items(ROWS) { Box(Modifier.fillMaxWidth().height(TALL * 3 / ROWS).background(CONTENT)) }
            }
        }
    }
}

private val WIDE = 120.dp
private val TALL = 160.dp
private const val ROWS = 12
