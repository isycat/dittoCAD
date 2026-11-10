package dittocad.ui

import dittocad.viewport.Painted
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What tells the selection's hidden parts from those seen: the painted frame's own triangles, in order. */
class HiddenDrawingTest {
    @Test
    fun theSeenMaskIsWhiteWherePickedFacesArePaintedClearElsewhereAndLeavesEdgesAndSheetsOut() {
        // A triangle of face 1, an edge's stroke, a triangle of face 2, then a construction plane's sheet, whose id is
        // past the scene's two faces, back to front.
        val painted = Painted(
            floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 2f, 2f, 3f, 2f, 2f, 3f, 5f, 5f, 6f, 5f, 5f, 6f, 7f, 7f, 8f, 7f, 7f, 8f),
            IntArray(CORNERS * 4),
            intArrayOf(1, 0, 2, 3),
        )
        val everywhere = ScreenBox(0f, 0f, 10f, 10f)
        val mask = seenMask(painted, booleanArrayOf(false, true, false), BooleanArray(3), everywhere)
        val (where, colours) = mask.where to mask.colours
        assertEquals(
            listOf(0f, 0f, 1f, 0f, 0f, 1f, 5f, 5f, 6f, 5f, 5f, 6f),
            where.toList(),
            "the faces' triangles, in order, no stroke or sheet",
        )
        assertEquals(listOf(WHITE, WHITE, WHITE, CLEAR, CLEAR, CLEAR), colours.toList(), "face 1 picked, face 2 not")
        assertTrue(mask.covered, "face 2 painted over face 1")
        val underTool = seenMask(painted, booleanArrayOf(false, true, false), booleanArrayOf(false, false, true), everywhere)
        assertEquals(listOf(0f, 0f, 1f, 0f, 0f, 1f), underTool.where.toList(), "face 2, a see-through tool's, hides nothing")
        assertFalse(underTool.covered, "so nothing covers face 1, and nothing is drawn")
    }

    @Test
    fun theMaskLeavesOutWhatIsPaintedBeforeThePickedFacesAndWhatIsOffThem() {
        // Face 2 behind, then face 1 picked, then face 2 over it, then face 2 far off on the screen, back to front.
        val painted = Painted(
            floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 50f, 50f, 51f, 50f, 50f, 51f),
            IntArray(CORNERS * 4),
            intArrayOf(2, 1, 2, 2),
        )
        val (where, colours) = seenMask(painted, booleanArrayOf(false, true, false), BooleanArray(3), ScreenBox(0f, 0f, 1f, 1f)).let {
            it.where to
                it.colours
        }
        assertEquals(6 * 2, where.size, "the picked triangle and the one over it, nothing behind or off them")
        assertEquals(listOf(WHITE, WHITE, WHITE, CLEAR, CLEAR, CLEAR), colours.toList())
        val none = seenMask(painted, booleanArrayOf(false, false, false), BooleanArray(3), ScreenBox(0f, 0f, 1f, 1f))
        assertEquals(0, none.where.size, "nothing picked is painted: nothing to tell")
        assertTrue(none.covered, "so all of it is hidden")
    }

    private companion object {
        const val CORNERS = 3
        const val WHITE = -1
        const val CLEAR = 0
    }
}
