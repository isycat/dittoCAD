package dittocad.kernel

import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.WallWalk
import dittocad.kernel.construct.WallWalks
import dittocad.kernel.construct.crossing
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WallWalksTest {
    private val corner = listOf("base", "side", "wall").map(::FaceName)
    private val fit = Tolerance.DEFAULT

    private fun alongX(wall: Surface): WallWalk {
        val pair = listOf(Plane(Frame.WORLD), Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y)))
        return WallWalk(Vec3.ZERO, Vec3.X, 1.0, pair, wall, fit, wall.signedDistance(Vec3.ZERO))
    }

    @Test
    fun repeatedSlabEndsWalkOnceWhetherTheyCrossOrMiss() {
        val across = Plane(Frame.fromZ(Vec3.X, Vec3.X))
        val clear = Sphere(Frame.fromZ(Vec3(1.0, 2.0, 0.0), Vec3.Z), 1.0)
        assertEquals(1.0, checkNotNull(alongX(across).crossing()).x, fit.linear)
        assertNull(alongX(clear).crossing())
        for (wall in listOf(across, clear)) {
            val before = TracingWork.gradients
            val expected = alongX(wall).crossing()
            val one = TracingWork.gradients - before
            assertTrue(one > 0L)
            for (count in listOf(10, 1000)) {
                val walks = WallWalks()
                val start = TracingWork.gradients
                val done = MoveWork.wallWalks
                val reused = MoveWork.wallWalksReused
                repeat(count) { assertEquals(expected, walks.past(corner, alongX(wall))) }
                assertEquals(one, TracingWork.gradients - start)
                assertEquals(1L, MoveWork.wallWalks - done)
                assertEquals(count - 1L, MoveWork.wallWalksReused - reused)
                assertFailsWith<DroppedException> { whileStillWanted({ false }) { walks.past(corner, alongX(wall)) } }
            }
        }
    }

    @Test
    fun onlyTheSameSplineSupportsShareACrossing() {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val span = listOf(-2.0, 2.0)
        fun patch(across: Vec3) = BSplineSurface(1, 1, knots, knots, span.map { x -> span.map { Vec3.X * x + across * it } })
        val floor = patch(Vec3.Y)
        val side = patch(Vec3.Z)
        val walk = alongX(Plane(Frame.fromZ(Vec3.X, Vec3.X))).copy(surfaces = listOf(floor, side))
        val expected = checkNotNull(walk.crossing())
        assertEquals(1.0, expected.x, fit.linear)
        for (count in listOf(10, 1_000)) {
            val walks = WallWalks()
            val before = MoveWork.wallWalks
            repeat(count) { assertEquals(expected, walks.past(corner, walk.copy(surfaces = listOf(floor, side)))) }
            assertEquals(1L, MoveWork.wallWalks - before)
            assertEquals(expected, walks.past(corner, walk.copy(surfaces = listOf(patch(Vec3.Y), side))))
            assertEquals(2L, MoveWork.wallWalks - before)
        }
    }

    @Test
    fun twoEndsOnTheSameThreeFacesKeepTheirOwnCrossings() {
        val wall = Sphere(Frame.WORLD, 1.0)
        val right = alongX(wall)
        val left = right.copy(from = -Vec3.X * 0.5, out = -Vec3.X, side = wall.signedDistance(-Vec3.X * 0.5))
        val walks = WallWalks()
        val start = MoveWork.wallWalks
        repeat(2) {
            assertEquals(1.0, checkNotNull(walks.past(corner, right)).x, fit.linear)
            assertEquals(-1.0, checkNotNull(walks.past(corner, left)).x, fit.linear)
        }
        assertEquals(2L, MoveWork.wallWalks - start)
    }

    @Test
    fun aChangedSupportOrEndIsSearchedAgainUnderTheSameNames() {
        val walks = WallWalks()
        val first = alongX(Plane(Frame.fromZ(Vec3.X, Vec3.X)))
        val moved = alongX(Plane(Frame.fromZ(Vec3.X * 2.0, Vec3.X)))
        val changed = moved.copy(surfaces = listOf(Plane(Frame.WORLD), Plane(Frame.fromZ(Vec3.ZERO, Vec3.X - Vec3.Y))))
        for (walk in listOf(first, moved, changed, moved, moved.copy(extent = 2.0), moved.copy(surfaces = moved.surfaces.reversed()))) {
            val expected = walk.crossing()
            val start = TracingWork.gradients
            assertEquals(expected, walks.past(corner, walk))
            assertTrue(TracingWork.gradients > start)
        }
    }
}
