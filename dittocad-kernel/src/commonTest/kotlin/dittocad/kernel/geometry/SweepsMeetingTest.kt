package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Two walls a file writes as B-splines, each a profile swept straight up, meet along upright lines through where their
 * profiles meet: crossing where the profiles cross, touching where one runs onto the other and back, as a wall's piece
 * made anew runs back onto the wall it left (an RC buggy bearing's raised mark, KB-29). Traced, a touching line was
 * refused as too intricate a curve.
 */
class SweepsMeetingTest {
    /** A wall standing from z = -1 to z = 1 on the quadratic profile through [points]. */
    private fun wall(vararg points: Pair<Double, Double>) = BSplineSurface(
        2,
        1,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, 1.0, 1.0),
        points.map { (x, y) -> listOf(Vec3(x, y, -1.0), Vec3(x, y, 1.0)) },
    )

    /** A wall rising to a crest of 1 at x = 1, from 0 at x = 0 and x = 2. */
    private val crest = wall(0.0 to 0.0, 1.0 to 2.0, 2.0 to 0.0)

    @Test
    fun wallsWhoseProfilesCrossCrossAlongUprightLines() {
        val met = assertIs<SurfaceIntersection.Curves>(intersect(crest, wall(-1.0 to 0.5, 1.5 to 0.5, 4.0 to 0.5), Tolerance.DEFAULT))
        val xs = met.curves.map { assertIs<Line>(it) }.onEach { line ->
            assertTrue((line.direction cross Vec3.Z).length < 1e-12, "upright: $line")
            assertEquals(0.5, line.origin.y, 1e-12, "on the crossing wall")
        }.map { it.origin.x }.sorted()
        assertEquals(2, xs.size, "either side of the crest: $xs")
        assertEquals(1 - sqrt(0.5), xs.first(), 1e-12, "where the crest is half way up on its way up")
        assertEquals(1 + sqrt(0.5), xs.last(), 1e-12, "where the crest is half way up on its way down")
        assertTrue(met.touching.isEmpty(), "they cross, not touch")
    }

    @Test
    fun wallsWhoseProfilesTouchTouchAlongAnUprightLine() {
        val met = assertIs<SurfaceIntersection.Curves>(intersect(crest, wall(-1.0 to 1.0, 1.5 to 1.0, 4.0 to 1.0), Tolerance.DEFAULT))
        val line = assertIs<Line>(met.curves.single())
        assertEquals(1.0, line.origin.x, 1e-6, "at the crest")
        assertEquals(1.0, line.origin.y, 1e-9, "on the wall it touches")
        assertEquals(met.curves, met.touching, "touching, not crossing")
    }
}
