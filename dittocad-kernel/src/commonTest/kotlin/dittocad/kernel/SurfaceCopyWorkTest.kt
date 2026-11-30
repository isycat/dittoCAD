package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BasisWork
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.unshared
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PIECES = 6

/**
 * A copy of a B-spline surface that a thread traces on ([unshared]) is the same surface: how sharply it bends, read over
 * thousands of its points, is the surface's and read once. Each pair of solids over its budget in a collision search shares
 * its traces among four threads, each on copies of the faces' surfaces made for that pair, and every copy read its
 * bends again: on MiniSB, three times as much work as the traces it took over, a third more for the whole search.
 */
class SurfaceCopyWorkTest {
    /** A cubic patch of [PIECES] pieces each way, rippled in z by whole numbers alone. */
    private fun rippled(): BSplineSurface {
        val count = PIECES + 3
        val net = (0 until count).map { i -> (0 until count).map { j -> Vec3(i.toDouble(), j.toDouble(), ((i * j) % 5) / 4.0) } }
        return BSplineSurface(3, 3, cubicKnots(PIECES), cubicKnots(PIECES), net)
    }

    @Test
    fun aCopyOfASurfaceReadsNoneOfHowItBendsAgain() {
        val surface = rippled()
        val at = Vec3(PIECES / 2.0, PIECES / 2.0, 0.5)
        val bound = surface.curvatureBound(at, 0.5)
        assertTrue(bound > 0.0)
        val copy = surface.unshared()
        val before = BasisWork.filled
        val copied = copy.curvatureBound(at, 0.5)
        val read = BasisWork.filled - before
        assertEquals(bound, copied, "the copy bends as the surface does")
        assertEquals(0L, read, "functions worked out to read how the copy bends")
    }
}
