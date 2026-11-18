package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Report 646: an option's name was clipped. A row of choices keeps every option's name whole
 * on one line, in a narrow inspector too: names that will not fit side by side go onto the next line, never clipped.
 */
@OptIn(ExperimentalTestApi::class)
class ChoiceFitsTest {
    @Test
    fun everyOptionReadsWholeInANarrowPanel() = runComposeUiTest {
        val options = listOf("Fixed line", "X", "Y", "Z", "Construction line 12")
        setContent {
            MaterialTheme {
                Box(Modifier.width(260.dp)) { Choice("About", options, options.first(), { it }) {} }
            }
        }
        options.forEach { option ->
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText(option).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertEquals(1, layout.lineCount, "$option on one line")
            // The line's right end, not the paragraph's box, which a line laid out unwrapped takes as wide as allowed.
            assertTrue(layout.getLineRight(0) <= layout.size.width, "$option not clipped: ${layout.getLineRight(0)} in ${layout.size}")
            assertFalse(layout.didOverflowHeight, "$option not cut at the bottom")
        }
    }
}
