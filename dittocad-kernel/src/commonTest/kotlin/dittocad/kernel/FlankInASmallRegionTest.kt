package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A screw's flank and its nut's, many turns long, met only where a collision search's overlap of two parts lies: a little
 * of one turn. Each patch of the screw's flank, every turn of it, was asked how far the nut's lies from its middle, a
 * search of the nut's spread each, before it was dropped as lying out of the region. A patch further out of the region
 * than any of its reach is held to bend to is dropped without asking, and the screw is asked once at a corner that
 * patches side by side share.
 */
class FlankInASmallRegionTest {
    @Test
    fun flanksMetInALittleOfOneTurnSearchTheNutOnlyThere() {
        val screw = flank(0.0)
        val nut = flank(SPLAY)
        val region = Aabb(Vec3(ROOT - 0.5, -1.0, 0.0), Vec3(CREST + 0.5, 1.0, PITCH))
        val (before, evaluatedBefore) = nut.searches to screw.evaluations
        val shellsBefore = TracingWork.shells
        val met = assertIs<SurfaceIntersection.Curves>(intersect(screw, nut, Tolerance.DEFAULT, region))
        val (searched, evaluated) = (nut.searches - before) to (screw.evaluations - evaluatedBefore)
        val shells = TracingWork.shells - shellsBefore
        val curves = met.curves.map { assertIs<IntersectionCurve>(it) }
        assertTrue(curves.isNotEmpty(), "the flanks cross in the region")
        curves.forEach { curve ->
            (0..SAMPLES).map { curve.point(curve.knots.last() * it / SAMPLES) }.forEach {
                assertTrue(abs(screw.signedDistance(it)) + abs(nut.signedDistance(it)) < ON_BOTH, "$it lies on both")
            }
        }
        assertTrue(searched <= MOST_SEARCHES, "the nut was searched $searched times")
        assertTrue(evaluated <= MOST_EVALUATIONS, "the screw was evaluated $evaluated times")
        assertTrue(shells <= MOST_SHELLS, "the patches' turns were summed over $shells shells")
    }
}

private const val PER_TURN = 20
private const val TURNS = 12
private const val PITCH = 1.5
private const val ROOT = 7.0
private const val CREST = 8.0
private const val SPLAY = 0.03
private const val ON_BOTH = 1e-9
private const val SAMPLES = 50

/** What brings a cubic's control points at the angles of a circle out to it. */
private val SWELL = 3.0 / (2.0 + cos(2 * PI / PER_TURN))

/** Over the 426 searches the patches in and near the region make, and well under the 3 287 every turn's patches made. */
private const val MOST_SEARCHES = 550L

/**
 * Over the 16 038 times the screw is evaluated: 116 925 when how sharply it bends was sampled, a spread of its points
 * read for each surface, and 124 830 when each patch's corners were asked of it alone.
 */
private const val MOST_EVALUATIONS = 18_000L

/**
 * The most shells a patch's turn is summed over, a tenth above the 762 asked: each surface's turn is summed only as far
 * as it may leave the flanks' normals apart, and the nut's not at all where the screw's alone does not: 1,050 before.
 * Bent as proven, a little less than the sampled bends' half as much again, the turns are summed a shell or so further
 * before they reach that (606 then).
 */
private const val MOST_SHELLS = 840L

private fun helix(radius: Double, lift: Double): BSplineCurve = (PER_TURN * TURNS).let { pieces ->
    BSplineCurve(
        3,
        List(4) { 0.0 } + (1 until pieces).map { it.toDouble() / pieces } + List(4) { 1.0 },
        (0 until pieces + 3).map { i ->
            (2 * PI * i / PER_TURN).let { Vec3(radius * SWELL * cos(it), radius * SWELL * sin(it), lift + PITCH * i / PER_TURN) }
        },
    )
}

/** A thread's flank ruled between helices, the nut's [splay] steeper: the two cross midway up. */
private fun flank(splay: Double): BSplineSurface {
    val (from, to) = helix(ROOT, -splay) to helix(CREST, PITCH / 3 + splay)
    return BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), from.knots, listOf(from.points, to.points))
}
