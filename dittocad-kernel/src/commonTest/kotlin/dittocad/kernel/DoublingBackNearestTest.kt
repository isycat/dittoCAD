package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SCAN = 4000
private const val HEIGHT = 5.0
private const val MID = 2.0

/** How far a found nearest may lie beyond the nearest of a fine scan: the scan's own step. */
private const val SCAN_SLACK = 1e-6

/**
 * Evaluations a search of a point on the S may take, the first's spread aside: the spread's nearest often stands on the
 * other turn, and the search starts again from those beside the point (22 at most on the curve, 19 on the wall).
 */
private const val ON_SEARCH = 24L

/**
 * The nearest point of a cubic that doubles back on itself, an S, and of a wall extruded from it (report 399): the
 * spread a search starts from may stand on the wrong turn, and a step led by the slopes far off a tight turn runs past
 * the nearest. Every point of a grid round them finds the nearest of a fine scan, and a point on them costs a few
 * searches.
 */
class DoublingBackNearestTest {
    private val sways = listOf(10.0, 20.0, 30.0)

    private fun s(sway: Double, z: Double = 0.0) = listOf(
        Vec3(0.0, 0.0, z),
        Vec3(sway, 1.0, z),
        Vec3(-sway, 2.0, z),
        Vec3(0.0, 3.0, z),
    )

    private fun curve(sway: Double) = BSplineCurve(3, cubicKnots(1), s(sway))

    private fun wall(sway: Double) = BSplineSurface(
        3,
        1,
        cubicKnots(1),
        listOf(0.0, 0.0, HEIGHT, HEIGHT),
        s(sway).zip(s(sway, HEIGHT)) { low, high ->
            listOf(low, high)
        },
    )

    private val grid = (-40..40).flatMap { a -> (-10..20).map { b -> Vec3(a * 0.5, b * 0.5, MID) } }

    @Test
    fun everyPointFindsTheNearestOfAnSCurve() = sways.forEach { sway ->
        val curve = curve(sway)
        val scan = (0..SCAN).map { curve.point(it / SCAN.toDouble()) }
        val missed = grid.filter { p -> curve.point(curve.parameter(p)).distanceTo(p) > scan.minOf { it.distanceTo(p) } + SCAN_SLACK }
        assertEquals(emptyList(), missed, "points that missed the nearest of the S swaying $sway")
    }

    @Test
    fun everyPointFindsTheNearestOfAnSWall() = sways.forEach { sway ->
        val wall = wall(sway)
        val scan = (0..SCAN).map { wall.point(Vec2(it / SCAN.toDouble(), MID)) }
        val missed = grid.filter { p -> wall.point(wall.parameters(p)).distanceTo(p) > scan.minOf { it.distanceTo(p) } + SCAN_SLACK }
        assertEquals(emptyList(), missed, "points that missed the nearest of the wall swaying $sway")
    }

    @Test
    fun aPointOnTheSCostsAFewSearches() = sways.forEach { sway ->
        val (curve, wall) = curve(sway) to wall(sway)
        curve.parameter(Vec3.ZERO)
        wall.parameters(Vec3.ZERO)
        val on = (1 until 20).map { it / 20.0 }
        val curveMost = on.maxOf { t ->
            val before = curve.evaluations
            assertNear(curve.point(t), curve.point(curve.parameter(curve.point(t))), 1e-9, "the curve's point at $t")
            curve.evaluations - before - 2
        }
        val wallMost = on.maxOf { t ->
            val p = wall.point(Vec2(t, MID))
            val before = wall.evaluations
            wall.parameters(p)
            wall.evaluations - before
        }
        assertTrue(curveMost <= ON_SEARCH, "a point on the S swaying $sway took $curveMost evaluations")
        assertTrue(wallMost <= ON_SEARCH, "a point on the wall swaying $sway took $wallMost evaluations")
    }

    /**
     * A point far off a wide surface models where a search heads from only the few of the spread that may lie nearer
     * than the first nearest found: every one of them within reach was modelled, hundreds to thousands, and a cut
     * across a file's B-spline asked it of every point the tracing weighed (regression case 402).
     */
    @Test
    fun aFarPointModelsFewOfTheSpread() {
        val along = 0 until WIDE + 3
        val net = along.map { i -> along.map { j -> Vec3(i * 2.0, j * 2.0, -((i - 3) * (i - 3) + (j - 3) * (j - 3)) / GENTLE) } }
        val wide = BSplineSurface(3, 3, cubicKnots(WIDE), cubicKnots(WIDE), net)
        listOf(Vec3(10.0, 12.0, 60.0), Vec3(30.0, 5.0, -40.0), Vec3(1.0, 1.0, 5.0)).forEach { p ->
            wide.parameters(p)
            val before = wide.modelled
            wide.parameters(p + Vec3(STEP, 0.0, 0.0))
            val asked = wide.modelled - before
            assertTrue(asked <= FAR_MODELLED, "a point at $p modelled $asked of the spread")
        }
    }
}

/** A wide surface's pieces each way, how gently it bends, a step to a point beside one searched, and the most of its spread modelled: 19 at most. */
private const val WIDE = 16
private const val GENTLE = 40.0
private const val STEP = 0.01
private const val FAR_MODELLED = 24L
