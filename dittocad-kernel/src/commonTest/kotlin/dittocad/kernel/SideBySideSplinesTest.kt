package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val PER_TURN = 20
private const val TURNS = 2
private const val PITCH = 1.5
private const val ROOT = 7.0
private const val CREST = 8.0

/** What brings a cubic's control points at the angles of a circle out to it. */
private val SWELL = 3.0 / (2.0 + cos(2 * PI / PER_TURN))

/** How far the nut's flank lies along the axis from the screw's at its root and at its crest, the other way: they cross midway. */
private const val SPLAY = 0.03

/** The round's radius, how long it runs, and how high above it the plane crosses the wall it is carried on as. */
private const val ROUND = 0.1
private const val RUN = 60.0
private const val ABOVE = 0.3
private const val SLOPE = 0.5

private const val ON_BOTH = 1e-9
private const val SAMPLES = 200

/** The most cells each search looks at, about a quarter above what it takes. */
private const val FLANK_CELLS = 66_000L
private const val ROUND_CELLS = 6_900L
private const val PLANE_CELLS = 7_700L

private fun helix(radius: Double, lift: Double): BSplineCurve = (PER_TURN * TURNS).let { pieces ->
    BSplineCurve(
        3,
        List(4) { 0.0 } + (1 until pieces).map { it.toDouble() / pieces } + List(4) { 1.0 },
        (0 until pieces + 3).map { i ->
            (2 * PI * i / PER_TURN).let { Vec3(radius * SWELL * cos(it), radius * SWELL * sin(it), lift + PITCH * i / PER_TURN) }
        },
    )
}

/** A thread's flank ruled between helices, as a file gives one. */
private fun flank(splay: Double = 0.0): BSplineSurface {
    val (from, to) = helix(ROOT, -splay) to helix(CREST, PITCH / 3 + splay)
    return BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), from.knots, listOf(from.points, to.points))
}

/**
 * A round of [ROUND] where a floor meets a wall, along x for [RUN], as a rational B-spline: across it a quarter circle
 * from the floor to the wall, its high side where the wall would carry on.
 */
private fun round(): BSplineSurface {
    val quarter = listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, ROUND, 0.0), Vec3(0.0, ROUND, ROUND))
    val along = (0..3).map { Vec3(RUN * it / 3, 0.0, 0.0) }
    return BSplineSurface(
        2,
        3,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        cubicKnots(1),
        quarter.map { at -> along.map { it + at } },
        listOf(1.0, sqrt(0.5), 1.0).map { w -> List(along.size) { w } },
    )
}

/** A flat B-spline, bilinear, through [corner] spanning [first] and [second]. */
private fun sheet(corner: Vec3, first: Vec3, second: Vec3) = BSplineSurface(
    1,
    1,
    listOf(0.0, 0.0, 1.0, 1.0),
    listOf(0.0, 0.0, 1.0, 1.0),
    listOf(listOf(corner, corner + second), listOf(corner + first, corner + first + second)),
)

/**
 * Two B-splines that run side by side, as a file's screw thread lies in its nut's: both searched, neither answering by
 * a formula. A search of space cell by cell dropped a cell only once it lay further from a surface than it is wide, so
 * where two surfaces run a hundredth of a millimetre apart it cut every cell along them that small, and a file's
 * screw was refused against its nut as meeting it in too intricate a curve.
 */
class SideBySideSplinesTest {
    private fun curvesOf(a: BSplineSurface, b: BSplineSurface, region: Aabb): Pair<List<IntersectionCurve>, Long> {
        val before = TracingWork.cells
        val met = assertIs<SurfaceIntersection.Curves>(intersect(a, b, Tolerance.DEFAULT, region))
        return met.curves.map { assertIs<IntersectionCurve>(it) } to TracingWork.cells - before
    }

    private fun assertOnBoth(curve: IntersectionCurve, a: BSplineSurface, b: BSplineSurface) =
        (0..SAMPLES).map { curve.point(curve.knots.last() * it / SAMPLES) }.forEach {
            assertTrue(abs(a.signedDistance(it)) + abs(b.signedDistance(it)) < ON_BOTH, "$it lies on both")
        }

    /**
     * A nut's flank three degrees steeper than the screw's crosses it in a helix midway up and lies within three
     * hundredths of it everywhere else. Where they stay apart a cell is dropped once the two distances, their slopes
     * nearly cancelling, differ by more than they can change across it.
     */
    @Test
    fun flanksHundredthsApartMeetWhereTheyCross() {
        val screw = flank()
        val nut = flank(SPLAY)
        val (curves, cells) = curvesOf(screw, nut, screw.box)
        assertTrue(curves.isNotEmpty(), "the flanks cross")
        curves.forEach { assertOnBoth(it, screw, nut) }
        assertTrue(cells <= FLANK_CELLS, "the search looked at $cells cells")
    }

    /**
     * A plane crosses the wall a round is carried on as past its high side, above the round. Out there the round is its
     * side carried straight on, flat here: how sharply it bends across the side is not how the wall out there bends,
     * and taken as that, every cell along the curve was cut a thousandth of the round's size.
     */
    @Test
    fun aCurvePastASharpRoundsSideIsFoundInCellsAsWideAsTheWallIsFlat() {
        val round = round()
        val rise = Vec3(0.0, 1.0, SLOPE).normalized() * 2.0
        val plane = sheet(Vec3(-1.0, ROUND - 1.0, ROUND + ABOVE - SLOPE), Vec3.X * (RUN + 2.0), rise)
        val region = Aabb(Vec3(0.0, -ROUND, 0.0), Vec3(RUN, ROUND * 3, ROUND + ABOVE * 2))
        val (curves, cells) = curvesOf(round, plane, region)
        assertTrue(curves.isNotEmpty(), "the plane crosses the wall past the round")
        curves.forEach { curve ->
            assertOnBoth(curve, round, plane)
            assertTrue(round.beyond(curve.point(curve.knots.last() / 2)) > ABOVE / 2, "the curve lies past the round's side")
        }
        assertTrue(cells <= ROUND_CELLS, "the search looked at $cells cells")
    }

    /** The same past the round with a plane that answers by its formula, met over the round's own parameters and past its side. */
    @Test
    fun aPlanePastASharpRoundsSideIsMetInPatchesAsWideAsTheWallIsFlat() {
        val round = round()
        val plane = Plane(Frame.fromZ(Vec3(0.0, ROUND, ROUND + ABOVE), Vec3(0.0, -SLOPE, 1.0).normalized()))
        val region = Aabb(Vec3(0.0, -ROUND, 0.0), Vec3(RUN, ROUND * 3, ROUND + ABOVE * 2))
        val before = TracingWork.cells
        val met = assertIs<SurfaceIntersection.Curves>(intersect(plane, round, Tolerance.DEFAULT, region))
        val cells = TracingWork.cells - before
        val curves = met.curves.map { assertIs<IntersectionCurve>(it) }
        assertTrue(curves.isNotEmpty(), "the plane crosses the wall past the round")
        curves.forEach { curve ->
            (0..SAMPLES).map { curve.point(curve.knots.last() * it / SAMPLES) }.forEach {
                assertTrue(abs(plane.signedDistance(it)) + abs(round.signedDistance(it)) < ON_BOTH, "$it lies on both")
            }
        }
        assertTrue(cells <= PLANE_CELLS, "the search looked at $cells patches")
    }
}
