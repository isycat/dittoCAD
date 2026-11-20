package dittocad.kernel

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
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A flat flank crossing a sharp round's side carried on, a few microns past it, all along the round: as a coupler's
 * thread flank crosses its nut's thread just past the side of the nut's rounded crest, along seven turns. Searched in
 * space, every cell along the curve had to be as small as the round is sharp, for each reached over the side onto it,
 * and along those seven turns the search was refused as too intricate; met over the flank's own parameters, each patch of the flank bends as
 * little as the flank does, and the round turns the other's normal only across the sliver of the patch it reaches.
 */
class FlankBesideARoundTest {
    /** A round of [ROUND] along x for [RUN], a quarter circle across it from its side at the origin, rising from z = 0 towards y. */
    private fun round(): BSplineSurface {
        val quarter = listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, ROUND, 0.0), Vec3(0.0, ROUND, ROUND))
        val along = (0..3).map { Vec3(RUN * it / 3, 0.0, 0.0) }
        return BSplineSurface(
            2,
            3,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            quarter.map { at -> along.map { it + at } },
            listOf(1.0, sqrt(0.5), 1.0).map { w -> List(along.size) { w } },
        )
    }

    /** A flat flank along x through the line [OUT] past the round's side on its floor carried on, at [SLANT] to it. */
    private fun flank(): BSplineSurface {
        val up = Vec3(0.0, cos(SLANT), sin(SLANT)) * WIDTH
        val foot = Vec3(-1.0, -OUT, 0.0)
        val run = Vec3(RUN + 2.0, 0.0, 0.0)
        return BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(listOf(foot - up, foot - up + run), listOf(foot + up, foot + up + run)),
        )
    }

    @Test
    fun aFlankJustPastASharpRoundsSideMeetsItAlongItsWholeRunInFewCells() {
        val region = Aabb(Vec3(0.0, -ROUND, -ROUND), Vec3(RUN, ROUND, ROUND))
        listOf(flank() to round(), round() to flank()).forEach { (one, other) ->
            val before = TracingWork.cells
            val met = assertIs<SurfaceIntersection.Curves>(intersect(one, other, Tolerance.DEFAULT, region, PAST))
            val cells = TracingWork.cells - before
            val curve = assertIs<IntersectionCurve>(met.curves.single())
            val xs = curve.trace.points.map { it.x }
            assertTrue(xs.min() <= 0.0 && xs.max() >= RUN, "it runs the round's whole length, from x = ${xs.min()} to ${xs.max()}")
            curve.trace.points.forEach {
                assertTrue(abs(it.y + OUT) + abs(it.z) < 1e-9, "$it lies where the flank meets the round's floor carried on")
            }
            assertTrue(cells <= FEW_CELLS, "$cells cells looked at for it")
        }
    }

    private companion object {
        const val ROUND = 0.12
        const val RUN = 20.0

        /** How far past the round's side the flank meets its floor carried on. */
        const val OUT = 0.01

        /** How far past its side a face of the round reaches, as a loose file's edges do. */
        const val PAST = 0.014
        const val WIDTH = 0.5
        const val SLANT = 55.0 * PI / 180.0

        /**
         * The most cells either search looks at, about a fifth above what the slower takes. Searched in space it took
         * 68,000, the cells along the curve all as small as the round is sharp.
         */
        const val FEW_CELLS = 14_000L
    }
}
