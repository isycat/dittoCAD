package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A row showing faded under a list's end is clicked as any row is: only the arrow there takes a click, to scroll (the
 * flows walk on Support Wabeco: a part's row under the tree's top fade took no click, the band scrolled instead).
 */
@OptIn(ExperimentalTestApi::class)
class FadedRowClickTest {
    @Test
    fun aClickBesideTheArrowReachesTheRowUnderItAndTheArrowStillScrolls() = uiTest {
        val clicked = mutableStateListOf<Int>()
        val state = LazyListState()
        setContent {
            val scope = rememberCoroutineScope()
            Box(Modifier.size(300.dp, 400.dp).testTag(LIST)) {
                HintedLazyColumn(state = state) {
                    items(ROWS) { n ->
                        Text("row $n", Modifier.fillMaxWidth().height(32.dp).clickable { clicked += n })
                    }
                }
            }
            scope.launch { state.scrollToItem(SCROLLED_TO) }
        }
        waitForIdle()
        val list = onNodeWithTag(LIST).getBoundsInRoot()
        // Just inside the top, at the left, well clear of the arrow in the middle: the first row in view, faded.
        onNodeWithTag(LIST).performMouseInput { click(Offset(10f, 6f)) }
        waitForIdle()
        assertEquals(listOf(SCROLLED_TO), clicked.toList(), "the faded row under the band took the click (list at $list)")
        val before = state.firstVisibleItemIndex
        onNodeWithTag(LIST).performMouseInput { click(Offset(centerX, ARROW.toPx())) }
        mainClock.advanceTimeBy(SCROLL_TIME)
        waitForIdle()
        assertTrue(state.firstVisibleItemIndex < before, "the arrow scrolled up: ${state.firstVisibleItemIndex}")
    }

    private companion object {
        const val LIST = "list"

        // Under three heights of the list, past which it has a bar instead of the arrows.
        const val ROWS = 30
        const val SCROLLED_TO = 10

        /** How far in from the end the arrow's middle is. */
        val ARROW = 14.dp
        const val SCROLL_TIME = 1_000L
    }
}
