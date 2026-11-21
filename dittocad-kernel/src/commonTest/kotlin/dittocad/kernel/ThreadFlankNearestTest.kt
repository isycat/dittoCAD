package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.SpreadWork
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The nearest points of a thread's flank, as a file writes one: a strip a little across and turns long, so its spread
 * steps short across it and long along it. A point of the spread beside which no part of the flank comes near a point
 * is not asked where a search from it heads: its part reaches its neighbours, not a circle through the furthest of them
 * all round, which took in every point within a long step. A row of a piece's spread whose box lies further than the
 * nearest found yet is not read point by point. Every point still finds the nearest of a fine scan.
 */
class ThreadFlankNearestTest {
    private val along = TURNS * PER_TURN

    // The flank's net: across it from its root to its crest, rising as it goes out, each line round it a helix.
    private val flank = BSplineSurface(
        2,
        3,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        cubicKnots(along - 3),
        (0..2).map { k ->
            val (radius, rise) = (ROOT + k * DEPTH / 2) to (k * DEPTH / 2 * FLANK_SLOPE)
            (0 until along).map { n ->
                val turn = n * 2 * PI / PER_TURN
                Vec3(radius * cos(turn), radius * sin(turn), n * PITCH / PER_TURN + rise)
            }
        },
    )

    // Points just beside the flank and a little further off, on both sides, all along it.
    private val points = (1 until SAMPLES).flatMap { n ->
        val uv = Vec2(((n * GOLDEN) % 1.0) * 0.9 + 0.05, (n / SAMPLES.toDouble()) * 0.9 + 0.05)
        val (at, normal) = flank.point(uv) to flank.normal(uv)
        OFFSETS.map { at + normal * it }
    }

    @Test
    fun aPointBesideAFlankModelsOnlyThePartsThatMayBeNearer() {
        flank.parameters(Vec3.ZERO)
        val before = flank.modelled
        points.forEach { flank.parameters(it) }
        val modelled = flank.modelled - before
        assertTrue(modelled <= MOST_MODELLED, "the points beside the flank modelled $modelled of the spread")
    }

    @Test
    fun aPointBesideAFlankReadsOnlyTheRowsOfTheSpreadThatMayBeNearer() {
        flank.parameters(Vec3.ZERO)
        val before = SpreadWork.read
        points.forEach { flank.parameters(it) }
        val read = SpreadWork.read - before
        assertTrue(read <= MOST_READ, "the points beside the flank read $read points of the spread")
    }

    @Test
    fun everyPointBesideAFlankFindsTheNearestOfAScan() {
        val scan = (0..SCAN_ACROSS).flatMap { a ->
            (0..SCAN_ALONG).map { b -> flank.point(Vec2(a / SCAN_ACROSS.toDouble(), b * flank.knotsV.last() / SCAN_ALONG)) }
        }
        val missed = points.filter { p -> flank.point(flank.parameters(p)).distanceTo(p) > scan.minOf { it.distanceTo(p) } + SLACK }
        assertEquals(emptyList(), missed)
    }
}

private const val TURNS = 3
private const val PER_TURN = 20
private const val ROOT = 4.2
private const val DEPTH = 0.8
private const val PITCH = 1.5
private const val FLANK_SLOPE = 0.6
private const val SAMPLES = 120
private const val GOLDEN = 0.618034
private val OFFSETS = listOf(-0.3, -0.02, 0.02, 0.3)
private const val SCAN_ACROSS = 40
private const val SCAN_ALONG = 6000

/** How far a found nearest may lie beyond the nearest of a fine scan: the search's own rounding. */
private const val SLACK = 1e-6

/** Over the 1 551 the points model, and well under the 4 494 they modelled when each part was a circle round its point. */
private const val MOST_MODELLED = 2_000L

/** Over the 25 616 points the searches read, and well under the 54 180 they read when each piece near was read whole. */
private const val MOST_READ = 30_000L
