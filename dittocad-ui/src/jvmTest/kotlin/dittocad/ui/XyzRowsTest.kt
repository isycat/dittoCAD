package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A point's x, y and z unfolded: the first value on the label's own row, the others under it, [APART] between rows. */
@OptIn(ExperimentalTestApi::class)
class XyzRowsTest {
    @Test
    fun theFirstValueStaysOnTheLabelsRowAndTheOthersGoUnderIt() = uiTest {
        setContent {
            DittoTheme {
                Box(Modifier.width(320.dp)) {
                    XyzField("Through", listOf("1 mm", "2 mm", "3 mm"), expressionCheck(emptyMap(), Dimension.LENGTH)) { _, _ -> }
                }
            }
        }
        waitForIdle()
        fun boxes() = listOf("X", "Y", "Z").map { onNode(hasContentDescription("Through $it")).getUnclippedBoundsInRoot() }
        val folded = boxes()
        assertTrue(folded.all { it.top == folded[0].top }, "folded, the three stand on one row: $folded")
        onNodeWithText("Through").performClick()
        waitForIdle()
        val (x, y, z) = boxes()
        val label = onNodeWithText("Through").getUnclippedBoundsInRoot()
        val middle = (label.top + label.bottom) / 2
        assertTrue(middle > x.top && middle < x.bottom, "the first value on the label's row: $label beside $x")
        assertEquals(x.left, y.left, "one under the other")
        assertEquals(x.left, z.left, "one under the other")
        assertEquals(APART, y.top - x.bottom, "between the first and the second")
        assertEquals(APART, z.top - y.bottom, "between the second and the third")
    }

    private companion object {
        val APART = 6.dp
    }
}
