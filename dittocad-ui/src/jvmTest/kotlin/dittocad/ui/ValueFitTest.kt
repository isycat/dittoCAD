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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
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
                Box(Modifier.width(PANEL)) { XyzField("Through", values, { FieldCheck.Valid(null, it) }) { _, _ -> } }
            }
        }
        waitForIdle()
        val box = { axis: String -> onNodeWithTag("$XYZ_FIELD:Through:$axis") }
        val panel = with(density) { PANEL.roundToPx() }
        fun check(what: String) = AXES.forEach { axis ->
            val shown = box(axis).captureToImage().toPixelMap()
            assertTrue(shown.width <= panel, "$what: the $axis box stays within the panel")
            val columns = inked(shown)
            assertTrue(columns.size > INK, "$what in the $axis box shows: ${columns.size} columns drawn")
            assertTrue(columns.first() > EDGE && columns.last() < shown.width - 1 - EDGE, "$what in the $axis box is not cut off: $columns")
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

    /**
     * The shared value field itself, as narrow as a value's box goes: what it lays out never runs wider than the room its
     * box leaves the text.
     */
    @Test
    fun theValueFieldLaysItsTextOutWithinItsBox() = uiTest {
        val typed = TextFieldState()
        var laid: () -> TextLayoutResult? = { null }
        setContent {
            DittoTheme {
                Box(Modifier.width(BOX)) {
                    ValueField(typed, Modifier.fillMaxWidth(), FieldLook().ofValue(), onTextLayout = { read -> laid = read })
                }
            }
        }
        val room = with(density) { (BOX - FIELD_INSET * 2).roundToPx() }
        (LONG - HUGE + "-98765432.87654").forEach { written ->
            typed.setTextAndPlaceCursorAtEnd(written)
            waitForIdle()
            val width = checkNotNull(laid()).let { it.getLineRight(0) - it.getLineLeft(0) }
            assertTrue(width > 0 && width <= room, "$written is drawn $width wide, in $room")
        }
    }

    /** Every value's box draws its text at the one size values have, however long the value (owner, 2026-12-09). */
    @Test
    fun everyValueIsDrawnAtOneSize() = uiTest {
        val typed = TextFieldState()
        val sizes = mutableSetOf<TextUnit>()
        var wanted: TextUnit? = null
        setContent {
            DittoTheme {
                wanted = FieldLook().ofValue().style().fontSize
                Box(Modifier.width(BOX)) {
                    ValueField(typed, Modifier.fillMaxWidth(), FieldLook().ofValue(), onTextLayout = { read ->
                        read()?.let { sizes += it.layoutInput.style.fontSize }
                    })
                }
            }
        }
        LONG.forEach { written ->
            typed.setTextAndPlaceCursorAtEnd(written)
            waitForIdle()
        }
        assertEquals(setOf(checkNotNull(wanted)), sizes, "the sizes values were drawn at")
    }

    @Test
    fun aPlainNumberIsRoundedToTheDocumentsPlacesThenFewerMarkedAsCutShort() {
        assertEquals(listOf("-17.3", "-17…"), shortenings("-17.320", 1).toList())
        assertEquals(listOf("80.1235°", "80.123…°", "80.12…°", "80.1…°", "80…°"), shortenings("80.123456°", 4).toList())
        assertEquals("80.1235 deg", shortenings("80.123456 deg", 4).first())
        assertEquals("-9.1", shortenings("-9.100004", 4).first(), "its noughts dropped as the app drops them")
        assertEquals(listOf("-17…"), shortenings("-17.3", 4).toList(), "a number within the document's places is marked where it is cut")
        assertEquals("34.6…mm", shortenings("34.64101615137755mm", 4).toList()[3])
        assertEquals("35…", shortenings("34.64101615137755 mm", 4).last(), "a length in the length unit goes without it last")
        assertEquals("80…°", shortenings("80.123456°", 4).last(), "an angle keeps its sign")
        assertEquals(listOf("123456789…", "1.235E+8…", "1.23E+8…", "1.2E+8…", "1E+8…"), shortenings("123456789.0", 1).toList().takeLast(5))
        assertEquals(emptyList(), shortenings("width * 2").toList(), "an expression is never rounded")
    }

    /**
     * The roundings, worked out on the number's digits so the browser's window has them too, are those of Java's
     * decimals, half away from nought, carries, noughts and long numbers alike.
     */
    @Test
    fun aNumbersRoundingsAreThoseOfDecimalArithmetic() {
        val random = kotlin.random.Random(SEED)
        val cases = listOf("-0.04", "0.96", "9.96", "-9.95", "99999.5", "999999", "0.0", "007.25", "-123456.789", "10000") +
            List(CASES) {
                val integer = random.nextLong(0, 10_000_000_000L).toString().take(1 + random.nextInt(11))
                val fraction = List(random.nextInt(0, 6)) { listOf('0', '4', '5', '9', '3')[random.nextInt(5)] }.joinToString("")
                (if (random.nextBoolean()) "-" else "") + integer + if (fraction.isEmpty()) "" else ".$fraction"
            }
        cases.forEach { whole ->
            val value = java.math.BigDecimal(whole)
            val decimals = whole.substringAfter('.', "").length
            val rounded = (decimals - 1 downTo 0).map { value.setScale(it, java.math.RoundingMode.HALF_UP).toPlainString() }
            val long = value.abs() >= java.math.BigDecimal.TEN.pow(4)
            val figures = if (long) (4 downTo 1).map { value.round(java.math.MathContext(it)).toString() } else emptyList()
            assertEquals((rounded + figures).map { "$it…" }, shortenings(whole, decimals).toList(), whole)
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
        val BOX = VALUE_LEAST
        val AXES = listOf("x", "y", "z")
        const val HUGE = "-98765432109.87654"
        val LONG = listOf("1", "-1234.5678", "34.64101615137755 mm", "-17.320508075688775", "123456789.123", HUGE)
        const val ALIKE = 0.3f

        // More columns than a stray edge: a "1" in the theme's font inks four.
        const val INK = 2
        const val EDGE = 2
    }
}
