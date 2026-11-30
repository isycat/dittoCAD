package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A B-spline whose side lies within a file's accuracy of one point, and one whose side is that point, are bounded for
 * how sharply they bend beside it: only the second closes, and both bend without bound only at the point itself.
 */
class NearlyClosingSidesTest {
    /** A cone's sheet from [from] of the way out from its apex at the origin to its rim, a quarter round, read from a file of 0.01 mm accuracy. */
    private fun fan(from: Double): BSplineSurface {
        val rim = listOf(Vec3(1.0, 0.0, 1.0), Vec3(1.0, 1.0, 1.0), Vec3(0.0, 1.0, 1.0))
        val net = rim.map { p -> listOf(p * from, p) }
        return BSplineSurface(2, 1, listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0), net).also { it.fileAccuracy = FILE }
    }

    /** The bound within a reach of the point a share [v] of the way along a [surface] from its first side is at least the bend there, and finite. */
    private fun bendBeside(surface: BSplineSurface, v: Double) {
        listOf(1e-4, 1e-6).forEach { reach ->
            val uv = Vec2(0.5, v)
            val bound = surface.bends.bound(surface.point(uv), reach)
            val bend = surface.curvature(uv)
            assertTrue(bound.isFinite() && bound >= bend * (1 - 1e-9), "within $reach at $uv: $bound for a bend of $bend")
        }
    }

    @Test
    fun aSideWithinTheFilesAccuracyOfAPointIsNoPoint() {
        // Its first side spreads 0.008 mm, under the file's 0.01: it was taken to close, factored as though it did and
        // given no bound, and a search beside it halved its cells to a ten-millionth of its region.
        bendBeside(fan(0.0057), 0.004)
    }

    @Test
    fun aSurfaceIsBoundedBesideThePointItClosesTo() {
        // A piece reaching the point is halved towards it as far as a search reaches: one no wider than the file's
        // accuracy was left with no bound, as was any point within 0.01 mm of the apex.
        bendBeside(fan(0.0), 0.003)
    }

    private companion object {
        const val FILE = 0.01
    }
}
