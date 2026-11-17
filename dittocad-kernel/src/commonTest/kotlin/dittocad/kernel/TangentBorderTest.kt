package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/** The most cells each region may take, a quarter above what it takes; 200,000 were spent on either before it was given up. */
private val MOST_CELLS = listOf(58_000L, 118_000L)

/**
 * A fitted round leaves the face it rounds level with it along its own border, and the plane of that face was covered
 * beside the border down to the smallest cell, the two never further apart than a cell is wide there: a cut by that
 * plane was given up as too intricate (cut bench cup "solid 15.face91", one cut of a pick 200,681 cells, now 3,834).
 * A patch the other cannot reach by its slope and bend is left, and one along the border that stays level is the border.
 */
class TangentBorderTest {
    /** A round's strip, a cubic each way: it leaves the plane z = 0 along its border y = 0, level there, and rises to y = 2. */
    private val knots = List(4) { 0.0 } + List(4) { 1.0 }
    private val strip = BSplineSurface(
        3,
        3,
        knots,
        knots,
        (0..3).map { 2.0 * it }.map { x -> listOf(Vec3(x, 0.0, 0.0), Vec3(x, 0.7, 0.0), Vec3(x + 0.1, 1.5, 0.4), Vec3(x, 2.0, 1.2)) },
    )

    @Test
    fun aPlaneAStripLeavesLevelAlongItsBorderIsMetWithoutCoveringThePlaneBesideIt() {
        val floor = Plane(Frame.WORLD)
        listOf(strip.box, Aabb(Vec3(1.0, -0.5, -0.5), Vec3(5.0, 0.5, 0.5))).zip(MOST_CELLS).forEach { (region, most) ->
            val before = TracingWork.cells
            val met = intersect(floor, strip, Tolerance.DEFAULT, region)
            val cells = TracingWork.cells - before
            assertTrue(met is SurfaceIntersection.Curves && met.curves.isEmpty(), "within $region the two meet in $met")
            assertTrue(cells <= most, "$cells cells within $region")
        }
    }
}
