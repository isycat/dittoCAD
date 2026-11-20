package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A number too long for its value box never vanishes or is cut off (owner, 2026-11-20: the point tool's x, y and z
 * boxes showed empty): it is drawn smaller to fit, else rounded with "…" until it takes the keyboard, and the box keeps
 * its width whatever it holds.
 */
@OptIn(ExperimentalTestApi::class)
class ValueFitTest {
    @Test
    fun aNumberTooLongForItsBoxShowsWholeAndTheBoxKeepsItsWidth() = uiTest {
        var values by mutableStateOf(listOf("", "", ""))
        setContent {
            DittoTheme {
                Box(Modifier.width(PANEL)) { XyzField("Through", values, { FieldCheck.Valid(null, it) }) { _, _ -> } }
            }
        }
        waitForIdle()
        val box = { axis: String -> onNodeWithTag("$XYZ_FIELD:Through:$axis") }
        val empty = AXES.associateWith { box(it).captureToImage().toPixelMap() }
        fun check(what: String) = AXES.forEach { axis ->
            val shown = box(axis).captureToImage().toPixelMap()
            assertEquals(empty.getValue(axis).width, shown.width, "$what: the $axis box keeps its width")
            val columns = inked(empty.getValue(axis), shown)
            assertTrue(columns.size > INK, "$what in the $axis box shows: ${columns.size} columns drawn")
            assertTrue(columns.first() > EDGE && columns.last() < shown.width - 1 - EDGE, "$what in the $axis box is not cut off: $columns")
        }
        LONG.forEach { value ->
            values = listOf(value, value, value)
            waitForIdle()
            check(value)
        }
        // Typed in, it is whole, smaller, the rest of it scrolled to; let go, it fits again.
        box("x").performClick()
        waitForIdle()
        values = listOf("-34.64101615137755 mm", "12.5 mm", "10 mm")
        waitForIdle()
        assertTrue(inked(empty.getValue("x"), box("x").captureToImage().toPixelMap()).size > INK)
    }

    /** The shared value field itself: what it lays out never runs wider than the room its box leaves the text. */
    @Test
    fun theValueFieldLaysItsTextOutWithinItsBox() = uiTest {
        var value by mutableStateOf(TextFieldValue(""))
        var laid: TextLayoutResult? = null
        setContent {
            DittoTheme {
                Box(Modifier.width(BOX)) {
                    Field(value, { value = it }, Modifier.fillMaxWidth(), FieldLook().ofValue(), onTextLayout = { laid = it })
                }
            }
        }
        val room = with(density) { (BOX - FIELD_INSET * 2).roundToPx() }
        LONG.forEach { written ->
            value = TextFieldValue(written)
            waitForIdle()
            val width = checkNotNull(laid).let { it.getLineRight(0) - it.getLineLeft(0) }
            assertTrue(width > 0 && width <= room, "$written is drawn $width wide, in $room")
        }
    }

    @Test
    fun aPlainNumberIsRoundedFewerAndFewerDecimalsMarkedAsCutShort() {
        assertEquals(listOf("-17.32…", "-17.3…", "-17…"), shortenings("-17.320").toList())
        assertEquals("34.6…mm", shortenings("34.64101615137755mm").toList()[12])
        assertEquals(listOf("123456789…", "1.235E+8…", "1.23E+8…", "1.2E+8…", "1E+8…"), shortenings("123456789.0").toList().takeLast(5))
        assertEquals(emptyList(), shortenings("width * 2").toList(), "an expression is never rounded")
    }

    /** The columns of [b] drawn differently from [a]: where its text stands. */
    private fun inked(a: PixelMap, b: PixelMap): List<Int> = (0 until minOf(a.width, b.width)).filter { x ->
        (0 until minOf(a.height, b.height)).any { y ->
            val (one, other) = a[x, y] to b[x, y]
            abs(one.red - other.red) + abs(one.green - other.green) + abs(one.blue - other.blue) > ALIKE
        }
    }

    private companion object {
        val PANEL = 300.dp
        val BOX = 68.dp
        val AXES = listOf("x", "y", "z")
        val LONG = listOf("1", "-1234.5678", "34.64101615137755 mm", "-17.320508075688775", "123456789.123", "-98765432109.87654")
        const val ALIKE = 0.3f
        const val INK = 4
        const val EDGE = 2
    }
}
