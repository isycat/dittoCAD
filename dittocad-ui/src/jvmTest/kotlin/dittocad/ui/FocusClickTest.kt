package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * The click that gives a value box the keyboard selects its whole value, however long the click was held, so what is
 * typed next replaces it; the clicks and keys after it place the caret as usual (regression case 212, no time limits).
 */
@OptIn(ExperimentalTestApi::class)
class FocusClickTest {
    private fun ComposeUiTest.field(): SemanticsNodeInteraction {
        setContent {
            DittoTheme {
                Column(Modifier.width(320.dp)) {
                    NumberField("Width", "20 mm", expressionCheck(emptyMap(), Dimension.LENGTH), {})
                    NumberField("Depth", "35 mm", expressionCheck(emptyMap(), Dimension.LENGTH), {})
                }
            }
        }
        return onNodeWithTag("$NUMBER_FIELD:Width")
    }

    private fun ComposeUiTest.text() = onNode(textOf(hasTestTag("$NUMBER_FIELD:Width")))

    private fun ComposeUiTest.selection() = text().fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    @Test
    fun aClickThatFocusesAValueBoxSelectsItsWholeValueAndTheNextPlacesTheCaret() = uiTest {
        val box = field()
        box.performMouseInput { click(Offset(width - 2f, height / 2f)) }
        waitForIdle()
        text().assertIsFocused()
        assertEquals(TextRange(0, 2), selection(), "the value selected, without its unit")
        // Apart from the first, so no double click.
        mainClock.advanceTimeBy(HELD_MILLIS)
        box.performMouseInput { click(Offset(width / 2f, height / 2f)) }
        waitForIdle()
        assertEquals(true, selection().collapsed, "a second click puts the caret down: ${selection()}")
    }

    @Test
    fun aTapThatFocusesAValueBoxSelectsItsWholeValue() = uiTest {
        val box = field()
        box.performClick()
        waitForIdle()
        assertEquals(TextRange(0, 2), selection(), "tapped in its middle")
    }

    @Test
    fun aClickHeldLongSelectsTheWholeValueAllTheSame() = uiTest {
        val box = field()
        box.performMouseInput {
            moveTo(Offset(width - 2f, height / 2f))
            press()
            advanceEventTime(HELD_MILLIS)
            release()
        }
        waitForIdle()
        mainClock.advanceTimeBy(HELD_MILLIS)
        assertEquals(TextRange(0, 2), selection(), "held ${HELD_MILLIS / MILLIS_PER_SECOND} s and let go")
    }

    @Test
    fun aKeyAfterTheFocusingClickMovesTheCaretAsUsual() = uiTest {
        val box = field()
        box.performMouseInput { click(Offset(width - 2f, height / 2f)) }
        waitForIdle()
        text().performKeyInput { pressKey(Key.DirectionLeft) }
        waitForIdle()
        assertNotEquals(TextRange(0, 2), selection(), "the arrow key is the user's own")
        assertEquals(true, selection().collapsed)
    }

    private companion object {
        const val HELD_MILLIS = 3_000L
        const val MILLIS_PER_SECOND = 1_000L
    }
}
