package dittocad.kernel

import dittocad.kernel.geometry.CarriedSide
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.DisplacingWork
import dittocad.kernel.geometry.Side
import dittocad.kernel.geometry.carriedAt
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A cylinder written as quarter circles, its pieces meeting only as their control points lie in line, carried along a
 * side by a push that tilts along it: the side goes as asked, and the wall bends no more sharply anywhere than a little
 * past its own curvature, across the quarters' joins and where the push ends along the rim.
 */
class CarriedSideTest {
    @Test
    fun aRimCarriedInPartBendsTheWallWithoutACrease() {
        // The push along the rim from a quarter of the way round to three quarters, its ends at joins of quarters.
        val asked = (0..COUNT).map { FROM + (TO - FROM) * it / COUNT }
        assertCarriedSmoothly(Side.START_V, asked.map { Vec2(it, 0.0) }) { it.x }
    }

    @Test
    fun aSeamCarriedBendsTheWallWithoutACreaseAcrossTheJoins() {
        // The strip the bend fades over, half way round, holds a join of quarters.
        assertCarriedSmoothly(Side.START_U, (0..COUNT).map { Vec2(0.0, it.toDouble() / COUNT) }) { it.y }
    }

    @Test
    fun aSideMadeFinerAgainPutsInOnlyTheKnotsMore() {
        // A side that misses its edge is asked again with a knot more each time: each knot goes into the net once, and
        // the side is the one made from the wall whole.
        val wall = Cylinder(Frame.WORLD, RADIUS).written(Vec3(-RADIUS, 0.0, 0.0), 0.0, HEIGHT, outward = true)
        val moves = (0..COUNT).map { it.toDouble() / COUNT }.map { t -> t to push(wall.normal(Vec2(t, 0.0)), t) }
        val side = CarriedSide(wall, Side.START_V, STRIP)
        val knots = listOf(KNOT_A, KNOT_B, KNOT_C)
        side.carried(moves)
        val before = DisplacingWork.knots
        val steps = knots.indices.map { side.carried(moves, knots = knots.take(it + 1)) }
        assertEquals(knots.size.toLong(), DisplacingWork.knots - before, "knots put in for three asks, each a knot more")
        val whole = assertNotNull(CarriedSide(wall, Side.START_V, STRIP).carried(moves, knots = knots))
        assertEquals(whole.net, assertNotNull(steps.last()).net, "the side made finer step by step is the side made finer at once")
    }

    /**
     * The wall carried along [side] by a push at each of [asked], its parameters there, read along the side by
     * [along]: the side goes as asked, and the wall bends nowhere much more sharply than the cylinder does.
     */
    private fun assertCarriedSmoothly(side: Side, asked: List<Vec2>, along: (Vec2) -> Double) {
        val wall = Cylinder(Frame.WORLD, RADIUS).written(Vec3(-RADIUS, 0.0, 0.0), 0.0, HEIGHT, outward = true)
        val moves = asked.map { uv -> along(uv) to push(wall.normal(uv), along(uv)) }
        val carried = assertNotNull(wall.carriedAt(side, moves, STRIP, finer = FINER))
        asked.forEach { uv ->
            val went = carried.point(uv) - wall.point(uv)
            assertTrue(went.distanceTo(push(wall.normal(uv), along(uv))) <= PUSH * SIDE_MISS, "$side at $uv went $went")
        }
        val sharpest = (0..GRID).flatMap { i -> (0..GRID).map { j -> Vec2(i.toDouble() / GRID, j.toDouble() / GRID) } }
            .maxOf { uv -> bend(carried::normal, carried::point, uv) }
        assertTrue(sharpest <= MOST_BEND / RADIUS, "$side: the wall bends at most ${MOST_BEND / RADIUS}, here $sharpest")
    }

    /** The push at [t] along a side, out along [normal] and tilting along the axis as a face moved beside it does. */
    private fun push(normal: Vec3, t: Double): Vec3 = (normal + Vec3(0.0, 0.0, GROWTH * t)) * PUSH

    /** How fast the normal turns against the way along the surface, from a short step before [uv] to one after it, each way. */
    private fun bend(normal: (Vec2) -> Vec3, point: (Vec2) -> Vec3, uv: Vec2): Double = listOf(Vec2(STEP, 0.0), Vec2(0.0, STEP))
        .map { uv - it to uv + it }.filter { (a, b) -> a.x >= 0.0 && a.y >= 0.0 && b.x <= 1.0 && b.y <= 1.0 }
        .maxOfOrNull { (a, b) -> (normal(b) - normal(a)).length / point(b).distanceTo(point(a)) } ?: 0.0

    private companion object {
        const val RADIUS = 10.0
        const val HEIGHT = 20.0
        const val PUSH = 0.05
        const val GROWTH = 4.0
        const val FROM = 0.25
        const val TO = 0.75
        const val COUNT = 96
        const val KNOT_A = 0.3
        const val KNOT_B = 0.55
        const val KNOT_C = 0.8
        const val GRID = 120
        const val STEP = 1e-4

        /** The share of the wall's height, in its parameters across the rim, the bend fades over. */
        const val STRIP = 0.5

        /** How many times finer along the rim the net is made: enough that it follows the push. */
        const val FINER = 2

        /** How far off its asked move a side carried may go, against the move: as near as a net this fine follows it. */
        const val SIDE_MISS = 1e-3

        /** How much sharper than the cylinder itself the carried wall may bend anywhere. */
        const val MOST_BEND = 1.1
    }
}
