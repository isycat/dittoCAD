package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The nearest point of a wall of two cubic pieces whose knots meet as a crease's do, written three times: where the pieces
 * pass on smoothly, as faces joined into one surface do, a search goes on across and is not made again on each side;
 * where they turn, each side is searched. Every point of a grid round them finds the nearest of a fine scan either way,
 * and a point off the smooth wall beside its seam costs a search of one piece.
 */
class SmoothSeamNearestTest {
    /** A wavy cubic in two pieces meeting at x 3: smooth there, or with its middle point raised into a corner. */
    private fun wall(turn: Double): BSplineSurface {
        val line = { z: Double ->
            listOf(
                Vec3(0.0, 0.0, z),
                Vec3(1.0, 1.5, z),
                Vec3(2.0, -0.5, z),
                Vec3(3.0, 0.5 + turn, z),
                Vec3(4.0, 1.5, z),
                Vec3(5.0, -1.0, z),
                Vec3(6.0, 0.0, z),
            )
        }
        return BSplineSurface(
            3,
            1,
            SEAM_KNOTS,
            listOf(0.0, 0.0, HEIGHT, HEIGHT),
            line(0.0).zip(line(HEIGHT)) { low, high ->
                listOf(low, high)
            },
        )
    }

    private val grid = (-4..28).flatMap { a -> (-12..12).map { b -> Vec3(a * 0.25, b * 0.25, MID) } }

    private fun missed(wall: BSplineSurface): List<Vec3> {
        val scan = (0..SCAN).map { wall.point(Vec2(2.0 * it / SCAN, MID)) }
        return grid.filter { p -> wall.point(wall.parameters(p)).distanceTo(p) > scan.minOf { it.distanceTo(p) } + SCAN_SLACK }
    }

    @Test
    fun everyPointFindsTheNearestOfASmoothSeam() = assertEquals(emptyList(), missed(wall(0.0)))

    @Test
    fun everyPointFindsTheNearestOfACorner() = listOf(-1.0, 1.0).forEach { turn ->
        assertEquals(emptyList(), missed(wall(turn)), "points that missed the nearest of the wall turned by $turn")
    }

    @Test
    fun aPointOffASmoothSeamCostsOneSearch() {
        val wall = wall(0.0)
        wall.parameters(Vec3.ZERO)
        val most = (1 until 20).maxOf { k ->
            val uv = Vec2(1.0 + (k - 10) * 0.02, MID)
            val p = wall.point(uv) + wall.normal(uv) * OFF
            val before = wall.evaluations
            wall.parameters(p)
            wall.evaluations - before
        }
        assertTrue(most <= ON_SEAM, "a point off the smooth seam took $most evaluations")
    }
}

/** Two cubic pieces over 0..1 and 1..2, the knot between written three times. */
private val SEAM_KNOTS = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 2.0, 2.0, 2.0, 2.0)
private const val HEIGHT = 4.0
private const val MID = 2.0
private const val SCAN = 4000

/** How far off the wall the points beside its seam lie. */
private const val OFF = 0.2

/** How far a found nearest may lie beyond the nearest of a fine scan: the scan's own step. */
private const val SCAN_SLACK = 1e-6

/** Evaluations a point [OFF] the wall beside its seam takes: 19, one search of the whole, where searches of each side took 40. */
private const val ON_SEAM = 24L
