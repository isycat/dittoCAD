package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A number too long for its value box never vanishes or is cut off (owner, 2026-11-20: the point tool's x, y and z
 * boxes showed empty), nor is drawn smaller than any other (owner, 2026-12-09): a point's boxes are as wide as their
 * values need at the document's places (2026-12-13); a box given less shows it rounded, then with "…", until it takes
 * the keyboard.
 */
@OptIn(ExperimentalTestApi::class)
class ValueFitTest {
    @Test
    fun aNumberTooLongForItsBoxShowsWhole() = uiTest {
        var values by mutableStateOf(listOf("", "", ""))
        setContent {
            DittoTheme {
                Box(Modifier.width(PANEL)) { XyzField("Through", values, expressionCheck(emptyMap(), Dimension.LENGTH)) { _, _ -> } }
            }
        }
        waitForIdle()
        val box = { axis: String ->
            onNode(hasContentDescription("Through ${axis.uppercase()}") and hasAnyAncestor(hasTestTag("$XYZ_FIELD:Through")))
        }
        val panel = with(density) { PANEL.roundToPx() }
        fun check(what: String) = AXES.forEach { axis ->
            val shown = box(axis).captureToImage().toPixelMap()
            assertTrue(shown.width <= panel, "$what: the $axis box stays within the panel")
            val columns = inked(shown)
            assertTrue(columns.size > INK, "$what in the $axis box shows: ${columns.size} columns drawn")
            assertTrue(columns.last() < shown.width - 1 - EDGE, "$what in the $axis box is not cut off: $columns")
        }
        LONG.forEach { value ->
            values = listOf(value, value, value)
            waitForIdle()
            check(value)
        }
        // Typed in, it is whole, the rest of it scrolled to; let go, it fits again.
        box("x").performClick()
        waitForIdle()
        values = listOf("-34.64101615137755 mm", "12.5 mm", "10 mm")
        waitForIdle()
        assertTrue(inked(box("x").captureToImage().toPixelMap()).size > INK)
    }

    @Test
    fun aPlainNumberIsRoundedToTheDocumentsPlaces() {
        assertEquals("-17.3", shownAt("-17.320", 1))
        assertEquals("80.1235°", shownAt("80.123456°", 4))
        assertEquals("80.1235 deg", shownAt("80.123456 deg", 4))
        assertEquals("-9.1", shownAt("-9.100004", 4), "its noughts dropped as the app drops them")
        assertEquals("-17.3", shownAt("-17.3", 4), "a number within the document's places stays as it is")
        assertEquals("width * 2.12345", shownAt("width * 2.12345", 1), "an expression is never rounded")
    }

    /** The rounding, worked out on the number's digits so the browser's window has it too, is that of Java's decimals, half away from nought. */
    @Test
    fun aNumbersRoundingIsThatOfDecimalArithmetic() {
        val random = kotlin.random.Random(SEED)
        val cases = listOf("1.96", "9.96", "-9.95", "99999.5", "007.25", "-123456.789") +
            List(CASES) {
                val integer = random.nextLong(1, 10_000_000_000L).toString().take(1 + random.nextInt(11))
                val fraction = List(random.nextInt(1, 6)) { listOf('0', '4', '5', '9', '3')[random.nextInt(5)] }.joinToString("")
                (if (random.nextBoolean()) "-" else "") + "$integer.$fraction"
            }
        cases.forEach { whole ->
            (0 until whole.substringAfter('.').length).forEach { places ->
                val rounded = java.math.BigDecimal(whole).setScale(places, java.math.RoundingMode.HALF_UP)
                assertEquals(0, rounded.compareTo(java.math.BigDecimal(shownAt(whole, places))), "$whole to $places")
            }
        }
    }

    /**
     * The columns of the box [b] drawn differently from its fill, in its middle rows, clear of its rounded corners: where
     * its text stands.
     */
    private fun inked(b: PixelMap): List<Int> {
        val fill = b[b.width / 2, 1]
        return (0 until b.width).filter { x ->
            (b.height / 4 until b.height * 3 / 4).any { y ->
                val other = b[x, y]
                abs(fill.red - other.red) + abs(fill.green - other.green) + abs(fill.blue - other.blue) > ALIKE
            }
        }
    }

    private companion object {
        const val SEED = 11
        const val CASES = 2000
        val PANEL = 300.dp
        val AXES = listOf("x", "y", "z")
        const val HUGE = "-98765432109.87654"
        val LONG = listOf("1", "-1234.5678", "34.64101615137755 mm", "-17.320508075688775", "123456789.123", HUGE)
        const val ALIKE = 0.3f

        // More columns than a stray edge: a "1" in the theme's font inks four.
        const val INK = 2
        const val EDGE = 2
    }
}
