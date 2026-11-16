package dittocad.kernel

import dittocad.kernel.exact.PredicateWork
import dittocad.kernel.math.Vec2
import dittocad.kernel.mesh.firstCrossing
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Before a face is meshed the pieces of its boundary are held against one another for a crossing. Two that share an
 * end cannot cross, and are told so without the exact turn of three points, which the point they share would take in
 * full: a boundary that crosses nowhere is passed with none, however many pieces it is drawn in. Counted, never timed.
 */
class BoundaryCrossingTest {
    private fun ring(pieces: Int, radius: Double, centre: Vec2) =
        List(pieces) { centre + Vec2(cos(2 * PI * it / pieces), sin(2 * PI * it / pieces)) * radius }

    /** A slanted four-sided outline, each side drawn in [pieces] pieces that lie in one line. */
    private fun slanted(pieces: Int): List<Vec2> {
        val corners = listOf(Vec2(0.0, 0.0), Vec2(90.0, 30.0), Vec2(70.0, 110.0), Vec2(-20.0, 80.0))
        return corners.indices.flatMap { at ->
            val (from, to) = corners[at] to corners[(at + 1) % corners.size]
            List(pieces) { from + (to - from) * (it.toDouble() / pieces) }
        }
    }

    private fun exactTurns(polygons: List<List<Vec2>>): Pair<Vec2?, Long> {
        val before = PredicateWork.orientations
        return firstCrossing(polygons) to PredicateWork.orientations - before
    }

    @Test
    fun aBoundaryThatCrossesNowhereIsPassedWithNoExactTurnHoweverManyItsPieces() {
        listOf(FEW, MANY).forEach { pieces ->
            val outline = slanted(pieces)
            val holes = listOf(ring(pieces, 12.0, Vec2(30.0, 50.0)), ring(pieces, 9.0, Vec2(55.0, 70.0)).asReversed())
            val (crossing, exact) = exactTurns(listOf(outline) + holes)
            assertNull(crossing, "a crossing of an outline of ${outline.size} pieces and two round holes")
            assertEquals(0L, exact, "turns told exactly for ${outline.size} pieces")
        }
    }

    @Test
    fun aBoundaryThatCrossesItselfIsStillFoundAndWhere() {
        // A bow tie: its two long sides cross at its middle.
        val (bow, _) = exactTurns(listOf(listOf(Vec2(0.0, 0.0), Vec2(40.0, 20.0), Vec2(40.0, 0.0), Vec2(0.0, 20.0))))
        assertNear(MIDDLE.x, assertNotNull(bow, "the bow tie's crossing").x, what = "x of the crossing")
        assertNear(MIDDLE.y, bow.y, what = "y of the crossing")
        // A hole drawn across the outline's side crosses it.
        val across = listOf(slanted(FEW), ring(FEW, 12.0, Vec2(45.0, 15.0)))
        assertNotNull(firstCrossing(across), "a hole across the outline's side")
        // Two outlines that meet at one corner cross nowhere.
        val square = listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0), Vec2(10.0, 10.0), Vec2(0.0, 10.0))
        assertNull(firstCrossing(listOf(square, square.map { it + Vec2(10.0, 10.0) })), "two squares corner to corner")
    }

    private companion object {
        const val FEW = 24
        const val MANY = 96
        val MIDDLE = Vec2(20.0, 10.0)
    }
}
