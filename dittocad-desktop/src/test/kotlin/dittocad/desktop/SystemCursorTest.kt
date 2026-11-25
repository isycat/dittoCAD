package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import java.awt.Point
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The part of a point a window's pointer event rounds away, from where the system's cursor is in the screen's pixels:
 * as this PC's screens place their points (2026-11-25): the main one 4K at 150% from 0, 0, and one at 125% whose
 * origin, x 3840, is its own first pixel.
 */
class SystemCursorTest {
    @Test
    fun aPointAtOneAndAHalfPixelsGivesTheThirdOfAPointRoundedAway() {
        // The cursor at pixel 1411 is at 940.67 points; the event says 941.
        assertEquals(Offset(0f, -0.5f), SystemCursor.fractionAt(Point(2520, 1411), Point(0, 0), 1.5 to 1.5, Point(1680, 941)))
        assertEquals(Offset(-0.5f, 0f), SystemCursor.fractionAt(Point(2521, 1410), Point(0, 0), 1.5 to 1.5, Point(1681, 940)))
    }

    @Test
    fun aScreenBesideTheMainOneScalesFromItsOwnFirstPixel() {
        val fraction = SystemCursor.fractionAt(Point(3845, 120), Point(3840, 110), 1.25 to 1.25, Point(3844, 118))
        assertEquals(0f, fraction.x, 1e-6f)
        assertEquals(0f, fraction.y, 1e-6f)
    }

    @Test
    fun aCursorFarFromTheEventAddsNothing() {
        assertEquals(Offset.Zero, SystemCursor.fractionAt(Point(2520, 1411), Point(0, 0), 1.5 to 1.5, Point(100, 941)))
    }
}
