package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.hessian
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The bend of the distance from a spline wall at a point past its side is measured on the sheet of that point's nearest:
 * the six points measured about it are searched for from that nearest, not over the whole wall again. Each of the six
 * weighing the whole wall held a core for over 50 s in the RC buggy's clash search.
 */
class BSplineBesideTest {
    /** A wavy patch of whole numbers, [PIECES] pieces each way: a wall's spline face as a file holds it. */
    private fun wall(): BSplineSurface = (0 until PIECES + 3).let { along ->
        val net = along.map { i -> along.map { j -> Vec3(i * 2.0, j * 2.0, ((i * 7 + j * 3) % 5 - 2) / 2.0) } }
        BSplineSurface(3, 3, cubicKnots(PIECES), cubicKnots(PIECES), net)
    }

    // Points past the wall's side at u's end, standing off it sideways and above: each one's nearest is on that side.
    private val past = (1..POINTS).map { k -> Vec3(2.0 * (PIECES + 2) + 3.0, 1.5 * k, 4.0 + 0.1 * k) }

    @Test
    fun theBendOfTheDistancePastASideWeighsTheSurfaceOncePerPoint() {
        val wall = wall()
        val before = wall.searches
        past.forEach { wall.hessian(it) }
        val searched = wall.searches - before
        assertTrue(searched <= POINTS, "$searched searches of the whole wall for the bend at $POINTS points; each was 7")
    }

    private companion object {
        const val PIECES = 6
        const val POINTS = 5
    }
}
