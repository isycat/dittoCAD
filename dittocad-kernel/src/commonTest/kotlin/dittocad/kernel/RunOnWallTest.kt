package dittocad.kernel

import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A wall run on past its borders, as when a face beside it moves, is the same wall where the file has it, at the same
 * parameters, one smooth wall with what runs on, and laid in pieces no longer than its own: a ruled wall whose lines
 * are not parallel, as a file's drafted wall is, met its run-on at a crease, and every curve across it was then traced
 * piece by piece through the whole region about it; one long piece read its bends so sparsely that every search near
 * it crept. How far it runs on follows the move, so a short trial move searches a short wall.
 */
class RunOnWallTest {
    // Straight lines along u, from a curved row to a wider one: the lines fan out, none parallel to the next.
    private val wall = BSplineSurface(
        1,
        2,
        listOf(0.0, 0.0, 3.0, 3.0),
        listOf(0.0, 0.0, 0.0, 10.0, 10.0, 10.0),
        listOf(
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(5.0, 2.0, 0.0), Vec3(10.0, 0.0, 0.0)),
            listOf(Vec3(-1.0, -1.0, 3.0), Vec3(5.0, 3.0, 3.0), Vec3(11.0, -1.0, 3.0)),
        ),
    )

    private val run = wall.runOnPastBorders(REACH, Tolerance.DEFAULT)

    @Test
    fun theFileWallKeepsItsPointsAndParameters() {
        for (i in 0..4) {
            for (j in 0..4) {
                val uv = Vec2(3.0 * i / 4, 10.0 * j / 4)
                assertTrue(run.point(uv).distanceTo(wall.point(uv)) <= 1e-9, "at $uv: ${run.point(uv)} for ${wall.point(uv)}")
            }
        }
    }

    @Test
    fun theWallRunsOnAsOneSmoothWallInPiecesNoLongerThanItsOwn() {
        assertEquals(1, run.smoothPieces.size, "no crease where the wall runs on: ${run.knotsU}")
        val along = run.knotsU.distinct()
        assertTrue(along.size > 4, "laid in pieces: $along")
        val stride = { a: Double, b: Double, v: Double -> run.point(Vec2(a, v)).distanceTo(run.point(Vec2(b, v))) }
        val longest = along.zipWithNext().maxOf { (a, b) -> (0..4).maxOf { k -> stride(a, b, k * 2.5) } }
        val own = (0..4).maxOf { k -> wall.point(Vec2(0.0, k * 2.5)).distanceTo(wall.point(Vec2(3.0, k * 2.5))) }
        assertTrue(longest <= own * (1 + 1e-9), "each piece $longest long, the wall's own $own")
        // The longest line, at the wall's side, runs on the whole way; the others by the same share of their slope.
        val first = run.point(Vec2(along.first(), 0.0))
        assertTrue(first.distanceTo(wall.point(Vec2(0.0, 0.0))) >= REACH * (1 - 1e-9), "runs on $REACH: $first")
    }

    @Test
    fun aSurfaceRunOnAgainIsTheOneMadeBefore() {
        assertSame(run, wall.runOnPastBorders(REACH, Tolerance.DEFAULT))
    }

    @Test
    fun aWallRunsOnAsFarAsTheMoveNeedsInHalvings() {
        val box = Solids.box(Vec3(30.0, 20.0, 10.0), "F1").orThrow()
        val most = box.runOnReach(Double.POSITIVE_INFINITY)
        assertEquals(most, box.runOnReach(1e9))
        assertEquals(most / 256, box.runOnReach(0.0))
        for (distance in listOf(0.1, 1.0, 3.0, -7.5, 20.0)) {
            val reach = box.runOnReach(distance)
            val halving = reach >= 8 * abs(distance) && reach < 16 * abs(distance)
            assertTrue(halving || reach == most || reach == most / 256, "$distance: $reach")
        }
    }

    @Test
    fun aWallAndItsRunOnAreOneSurfaceThatHoldsPointsPastTheFileBorderOnlyOnTheRunOn() {
        val tolerance = Tolerance.DEFAULT
        val at = wall.point(Vec2(1.5, 5.0))
        assertTrue(run.coincidesWith(wall, tolerance, at) && wall.coincidesWith(run, tolerance, at))
        assertTrue(run.coincidesWith(wall.runOnPastBorders(REACH / 2, tolerance), tolerance, at), "two run-ons of one wall")
        val moved = wall.copy(net = wall.net.map { row -> row.map { it + Vec3(0.0, 0.0, 1.0) } })
        assertTrue(!run.coincidesWith(moved, tolerance, at), "another wall")
        val past = run.point(Vec2(run.knotsU.first(), 5.0))
        val gap = { on: BSplineSurface -> past.distanceTo(on.point(on.parameters(past))) }
        assertTrue(gap(run) <= tolerance.linear && gap(wall) > tolerance.linear, "${'$'}{gap(run)} ${'$'}{gap(wall)}")
    }

    private companion object {
        const val REACH = 20.0
    }
}
