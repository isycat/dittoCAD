package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SCAN = 400
private const val SIZE = 10.0

/** How far a found nearest may lie beyond the nearest of a fine scan: about the scan's step squared over the gap. */
private const val SCAN_SLACK = 1e-3

/**
 * A point past a side of a surface of high degree, whose nearest is on the side: the search from the spread's nearest
 * settles there, and once it is known alone on its side no other of the piece's spread is searched from. Before the
 * side's own bend was weighed, every such point searched from up to a dozen more (most of a file's nearest points in a
 * move range lie past a side: 80% on the DC motor's solid 10).
 */
class PastTheSideNearestTest {
    /** One piece of degree five each way, a gentle dome whose side where u is most bows outward a little. */
    private val dome = BSplineSurface(
        5,
        5,
        List(6) { 0.0 } + List(6) { 1.0 },
        List(6) { 0.0 } + List(6) { 1.0 },
        (0..5).map { i ->
            (0..5).map { j ->
                val (x, y) = i / 5.0 to j / 5.0
                Vec3(x * SIZE + if (i == 5) (y - 0.5) * (y - 0.5) else 0.0, y * SIZE, -((x - 0.5) * (x - 0.5) + (y - 0.5) * (y - 0.5)))
            }
        },
    )

    /** Points past each of the four sides, a little above and below the surface, clear of the corners. */
    private val past = (1..9).flatMap { k ->
        val t = k / 10.0 * SIZE
        listOf(-1.0, 0.5).flatMap { z ->
            listOf(Vec3(-2.0, t, z), Vec3(SIZE + 2.0, t, z), Vec3(t, -2.0, z), Vec3(t, SIZE + 2.0, z))
        }
    }

    private val scan = (0..SCAN).flatMap { i -> (0..SCAN).map { j -> dome.point(Vec2(i / SCAN.toDouble(), j / SCAN.toDouble())) } }

    @Test
    fun aPointPastASideFindsTheNearestOfAFineScan() {
        val missed = past.filter { p -> dome.point(dome.parameters(p)).distanceTo(p) > scan.minOf { it.distanceTo(p) } + SCAN_SLACK }
        assertEquals(emptyList(), missed, "points past a side that missed the nearest")
        val off = past.filter { p -> dome.parameters(p).let { it.x != 0.0 && it.x != 1.0 && it.y != 0.0 && it.y != 1.0 } }
        assertEquals(emptyList(), off, "points past a side whose nearest is not on it")
    }

    @Test
    fun aPointPastASideSearchesOnlyFromTheSpreadsNearest() {
        dome.parameters(Vec3.ZERO)
        val most = past.maxOf { p ->
            val before = dome.evaluations
            dome.parameters(p)
            dome.evaluations - before
        }
        assertTrue(most <= PAST_SIDE, "a point past a side took $most evaluations")
    }
}

/** Evaluations a point past a side may take: one search from the spread's nearest (26; 57 when every one searched again). */
private const val PAST_SIDE = 30L
