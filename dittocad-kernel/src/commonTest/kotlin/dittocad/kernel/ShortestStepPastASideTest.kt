package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Marcher
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.PAST_BORDER
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A curve a little past the side of a sharp round, where the round is its side carried straight on: there it is
 * followed in the shortest steps taken past a border, for a longer step reaches back over the side, where the round
 * bends sharply, and is not proven. The halvings stopped half again above that shortest step, so the walk from a seed
 * there took no step at all: a thread's 370 mm curve against its nut's broke into 40 pieces, each ending where a seed
 * landed a few microns past a side.
 */
class ShortestStepPastASideTest {
    /** A round of [ROUND] along x for [RUN], as a rational B-spline: across it a quarter circle from a floor to a wall at y = [ROUND]. */
    private fun round(at: Vec3 = Vec3.ZERO): BSplineSurface {
        val quarter = listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, ROUND, 0.0), Vec3(0.0, ROUND, ROUND)).map { it + at }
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

    /** A flat B-spline at height [z], wider and longer than the round. */
    private fun level(z: Double): BSplineSurface {
        val corner = Vec3(-1.0, -1.0, z)
        val (first, second) = Vec3(RUN + 2.0, 0.0, 0.0) to Vec3(0.0, 2.0, 0.0)
        return BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(listOf(corner, corner + second), listOf(corner + first, corner + first + second)),
        )
    }

    @Test
    fun aSeedJustPastASharpRoundsSideIsFollowedInTheShortestSteps() {
        val region = Aabb(Vec3(0.0, -ROUND, 0.0), Vec3(RUN, ROUND * 3, ROUND * 4))
        val shortest = region.size.length * PAST_BORDER / JUMP_SHARES
        // Twice the shortest step past the side: a step half again as long reaches back to within its own length of it.
        val out = 2 * shortest
        val round = round()
        val meeting = Meeting(level(ROUND + out), round)
        val marcher = Marcher(meeting, region)
        val seed = Vec3(RUN / 2, ROUND, ROUND + out)
        assertTrue(abs(round.beyond(seed) - out) < 1e-9, "the seed lies ${round.beyond(seed)} past the round's side")
        assertTrue(!marcher.ends(seed), "the shortest step from the seed is proven")
        val trace = assertNotNull(marcher.trace(seed), "the curve through the seed is followed")
        val xs = trace.points.map { it.x }
        assertTrue(xs.max() - xs.min() > RUN / 2, "it runs along the round, from x = ${xs.min()} to ${xs.max()}")
        trace.points.forEach { assertTrue(abs(it.y - ROUND) + abs(it.z - ROUND - out) < 1e-9, "$it lies on the round's wall carried on") }
    }

    /**
     * A sharp round crossing a flat face's surface carried on past its side, wholly out there, is no curve of a face
     * that reaches no further past it, as a Boolean asks of two faces: no cell out there is searched. A coupler's thread
     * crossed the cowling's thread face's surface carried 0.1 mm past its side all along seven turns, and the cells
     * resolving it, as small as the cowling's thread is sharply rounded, were 1.6 million of a search refused at 200,000.
     */
    @Test
    fun aCurveWhollyPastWhereAFaceReachesIsNotSoughtForIt() {
        val region = Aabb(Vec3(0.0, -1.0, -ROUND * 2), Vec3(RUN, ROUND * 6, ROUND * 2))
        // A flat face's surface ending at y = 0, and the round across it carried on, 0.3 out.
        val flat = BSplineSurface(
            1,
            2,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(-1.0, RUN + 1.0).map { x -> listOf(Vec3(x, -1.0, 0.0), Vec3(x, -0.5, -SAG), Vec3(x, 0.0, 0.0)) },
        )
        val round = round(Vec3(0.0, OUT - ROUND * sqrt(0.75), -ROUND / 2))
        // Searched as far out as curves are followed, the round's cells all along it are cut as small as it is sharp,
        // and the search is refused as too intricate.
        val before = TracingWork.cells
        val met = assertIs<SurfaceIntersection.Curves>(intersect(flat, round, Tolerance.DEFAULT, region, Tolerance.DEFAULT.linear))
        val cells = TracingWork.cells - before
        assertTrue(met.curves.isEmpty(), "none is found for a face that ends at the flat surface's side")
        assertTrue(cells <= FEWER_CELLS, "$cells cells looked at for it")
    }

    private companion object {
        const val ROUND = 0.1
        const val RUN = 60.0

        /** How far past the flat surface's side the round crosses it carried on. */
        const val OUT = 0.3

        /** How far the flat face sags in its middle: a file's surface, not a plane. */
        const val SAG = 0.01

        /** How many shortest steps past a border make the margin a curve is followed out to there. */
        const val JUMP_SHARES = 64.0

        /** The most cells the search for a face that ends at the side looks at, about a quarter above what it takes. */
        const val FEWER_CELLS = 7_000L
    }
}
