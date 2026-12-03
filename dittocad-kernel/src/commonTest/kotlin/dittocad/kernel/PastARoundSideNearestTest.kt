package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

private const val RADIUS = 10.0
private const val HEIGHT = 10.0
private const val DEGREE = 5
private const val SCAN = 2000

/** How far past the side, down the wall, and out off it the points lie. */
private const val PAST = 2.0
private const val OUTS = 3

/** How far a found nearest may lie beyond the nearest of a fine scan: about the scan's step squared over the gap. */
private const val SCAN_SLACK = 1e-3

/**
 * A point past the side of a round wall where the side runs round it, as a cut across a cylinder does: the side bends
 * in space as the wall does across it, and within the wall not at all. The nearest found from the spread's nearest is
 * alone on its side, and no other of the spread is searched from: weighed by the side's whole bend in space, counted
 * twice with the wall's own, every such point searched from the rest of the spread again.
 */
class PastARoundSideNearestTest {
    /** A quarter turn of a wall about z, of degree five round it, straight up it; its side at the foot lies at z 0. */
    private val wall = BSplineSurface(
        DEGREE,
        1,
        List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 },
        listOf(0.0, 0.0, 1.0, 1.0),
        (0..DEGREE).map { i ->
            val angle = PI / 2 * i / DEGREE
            listOf(0.0, HEIGHT).map { z -> Vec3(RADIUS * cos(angle), RADIUS * sin(angle), z) }
        },
    )

    /** Points below the foot, from on the wall out, clear of its ends. */
    private val past = (1..9).flatMap { k ->
        val u = k / 10.0
        val (foot, out) = wall.point(Vec2(u, 0.0)) to wall.normal(Vec2(u, 0.0)).let { if (it.x + it.y < 0.0) it * -1.0 else it }
        (0 until OUTS).map { a -> foot + out * (a * 0.5) - Vec3(0.0, 0.0, PAST) }
    }

    @Test
    fun aPointPastARoundSideFindsTheNearestAndSearchesOnlyFromTheSpreadsNearest() {
        val scan = (0..SCAN).map { wall.point(Vec2(it / SCAN.toDouble(), 0.0)) }
        wall.parameters(Vec3.ZERO)
        val before = wall.otherSearches
        val missed = past.filter { p -> wall.point(wall.parameters(p)).distanceTo(p) > scan.minOf { it.distanceTo(p) } + SCAN_SLACK }
        assertEquals(emptyList(), missed, "points past the side that missed the nearest")
        assertEquals(0L, wall.otherSearches - before, "searches from the rest of the spread")
    }
}
