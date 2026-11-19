package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A drag of anything held over the end of a list scrolls it, slowly at first and faster the longer it stays, and stops
 * as the drag leaves the end or ends (docs/ux-standards.md, "A drag held at a list's end scrolls it").
 */
@OptIn(ExperimentalTestApi::class)
class DragScrollTest {
    @Test
    fun aDragHeldAtAListsEndScrollsItFasterTheLongerItStays() = runComposeUiTest {
        val drag = WindowDrag()
        lateinit var scrolled: () -> Int
        setContent {
            CompositionLocalProvider(LocalWindowDrag provides drag) {
                Box(Modifier.size(400.dp).followsDrags(drag).testTag(WINDOW)) {
                    val state = rememberScrollState()
                    scrolled = { state.value }
                    Column(Modifier.size(200.dp).scrollsWhileDragging(state).verticalScroll(state)) {
                        repeat(ROWS) { Text("row $it", Modifier.height(40.dp)) }
                    }
                }
            }
        }
        val window = onNodeWithTag(WINDOW)
        // Pressed beside the list, as a row carried out of another panel would be, and brought over its foot.
        window.performMouseInput {
            moveTo(Offset(300f, 300f))
            press()
        }
        window.performMouseInput { moveTo(Offset(100f, 100f)) }
        mainClock.advanceTimeBy(HALF_SECOND)
        assertEquals(0, scrolled(), "a drag in the middle of the list scrolls nothing")
        val foot = with(density) { 200.dp.toPx() } - 4f
        window.performMouseInput { moveTo(Offset(100f, foot)) }
        mainClock.advanceTimeBy(HALF_SECOND)
        val first = scrolled()
        mainClock.advanceTimeBy(HALF_SECOND)
        val second = scrolled() - first
        mainClock.advanceTimeBy(HALF_SECOND)
        val third = scrolled() - first - second
        assertTrue(first > 0, "held at the foot, the list scrolls")
        assertTrue(second > first && third > second, "faster the longer the drag stays: $first, $second, $third")
        window.performMouseInput { moveTo(Offset(100f, 100f)) }
        mainClock.advanceTimeBy(HALF_SECOND)
        val left = scrolled()
        mainClock.advanceTimeBy(HALF_SECOND)
        assertEquals(left, scrolled(), "it stops as the drag leaves the end")
        window.performMouseInput { moveTo(Offset(100f, 4f)) }
        mainClock.advanceTimeBy(HALF_SECOND)
        assertTrue(scrolled() < left, "held at the top, it scrolls back")
        window.performMouseInput { release() }
        val ended = scrolled()
        mainClock.advanceTimeBy(HALF_SECOND)
        assertEquals(ended, scrolled(), "and stops as the drag ends")
    }

    private companion object {
        const val WINDOW = "window"
        const val ROWS = 100
        const val HALF_SECOND = 500L
    }
}
