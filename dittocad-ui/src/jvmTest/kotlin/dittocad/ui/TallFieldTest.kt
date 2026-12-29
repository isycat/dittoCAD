package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.TextArea
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Owner, 2026-11-26 (UX-24): a field of several lines, as the bug report's description, starts its text at the top,
 * with no gap above the first line, however tall the box.
 */
@OptIn(ExperimentalTestApi::class)
class TallFieldTest {
    @Test
    fun aTallFieldsFirstLineIsAtItsTop() = uiTest {
        setContent {
            Box(Modifier.width(400.dp)) {
                TextArea("linked face", {}, "About", Modifier.fillMaxWidth().testTag("tall"), least = 8)
            }
        }
        waitForIdle()
        val pixels = onNodeWithTag("tall").captureToImage().toPixelMap()
        val fill = pixels[pixels.width / 2, pixels.height - 4]
        fun inked(y: Int) = (0 until pixels.width / 2).any { x ->
            val c = pixels[x, y]
            abs(c.red - fill.red) + abs(c.green - fill.green) + abs(c.blue - fill.blue) > 0.2f
        }
        val first = (4 until pixels.height - 4).first(::inked)
        assertTrue(first < pixels.height / 4, "the first line's ink starts at $first of ${pixels.height} px")
    }
}
