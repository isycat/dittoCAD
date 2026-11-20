package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/** A row's name too long for its row is one line, cut short, and the whole of it is in its tooltip (owner, 2026-11-20). */
@OptIn(ExperimentalTestApi::class)
class RowNameTest {
    @Test
    fun aLongNameIsOneLineAndItsTooltipSaysItWhole() = uiTest {
        val long = "extrusion of the left mounting bracket's outer profile, mirrored for the right side"
        setContent { MaterialTheme { Box(Modifier.width(140.dp)) { RowText(long) } } }
        waitForIdle()
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithTag(ROW_NAME).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(1, layouts.single().lineCount, "one line, the row never grows")
        onAllNodesWithText(long).assertCountEquals(1)
        onNodeWithTag(ROW_NAME).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(WAIT)
        waitForIdle()
        onAllNodesWithText(long).assertCountEquals(2)
    }

    @Test
    fun aShortNameHasNoTooltip() = uiTest {
        setContent { MaterialTheme { Box(Modifier.width(140.dp)) { RowText("plate") } } }
        onNodeWithTag(ROW_NAME).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(WAIT)
        waitForIdle()
        onAllNodesWithText("plate").assertCountEquals(1)
    }

    private companion object {
        const val WAIT = 1_000L
    }
}
