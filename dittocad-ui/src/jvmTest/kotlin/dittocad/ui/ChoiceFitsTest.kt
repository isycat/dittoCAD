package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.DittoTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An option's name is never cut: options whose names fit stand side by side, each whole on one line, and in a panel too
 * narrow for them the choice is a list instead.
 */
@OptIn(ExperimentalTestApi::class)
class ChoiceFitsTest {
    private fun ComposeUiTest.shown(options: List<String>) = setContent {
        DittoTheme { Box(Modifier.width(260.dp)) { Choice("About", options, options.first(), { it }) {} } }
    }

    @Test
    fun optionsThatFitStandSideBySideWhole() = uiTest {
        val options = listOf("Add", "Cut", "New")
        shown(options)
        options.forEach { option ->
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText(option).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertEquals(1, layout.lineCount, "$option on one line")
            // The line's right end, not the paragraph's box, which a line laid out unwrapped takes as wide as allowed.
            assertTrue(layout.getLineRight(0) <= layout.size.width, "$option not clipped: ${layout.getLineRight(0)} in ${layout.size}")
        }
    }

    @Test
    fun optionsThatDoNotFitAreChosenFromAList() = uiTest {
        val options = listOf("Fixed line", "X", "Y", "Z", "Construction line 12")
        shown(options)
        waitForIdle()
        onNodeWithText(options.last()).assertDoesNotExist()
        onNodeWithText(options.first()).performClick()
        waitForIdle()
        onNodeWithText(options.last()).assertExists()
    }
}
