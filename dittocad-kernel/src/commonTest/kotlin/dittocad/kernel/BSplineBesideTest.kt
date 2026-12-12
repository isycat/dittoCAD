package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.hessian
import dittocad.kernel.geometry.nearest
import dittocad.kernel.geometry.projection
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The bend of the distance from a spline wall at a point past its side is measured on the sheet of that point's nearest:
 * the six points measured about it are searched for from that nearest, not over the whole wall again. Each of the six
 * weighing the whole wall held a core for over 50 s in the RC buggy's collision search.
 */
class BSplineBesideTest {
    /** A wavy patch of whole numbers, [PIECES] pieces each way: a wall's spline face as a file holds it. */
    private fun wall(): BSplineSurface = (0 until PIECES + 3).let { along ->
        val net = along.map { i -> along.map { j -> Vec3(i * 2.0, j * 2.0, ((i * 7 + j * 3) % 5 - 2) / 2.0) } }
        BSplineSurface(3, 3, cubicKnots(PIECES), cubicKnots(PIECES), net)
    }

    /** Two such walls, the second turned to stand across the first. */
    private fun crossing(): Pair<BSplineSurface, BSplineSurface> = wall() to
        wall().let { w -> BSplineSurface(3, 3, w.knotsU, w.knotsV, w.net.map { row -> row.map { Vec3(it.x, it.z + 6.0, it.y - 4.0) } }) }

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

    /**
     * A point brought onto where two spline walls cross, by Newton's method, finds each step's point on each wall from the
     * last step's: each wall's whole spread is searched once, for the first point, however many steps it takes. Every step
     * searched both walls whole, the most of the RC buggy's collision search.
     */
    @Test
    fun aPointBroughtOntoWhereTwoWallsCrossSearchesEachWallWholeOnce() {
        val (wall, across) = crossing()
        val (before, acrossBefore) = wall.searches to across.searches
        val met = Meeting(wall, across).nearest(Vec3(6.0, 4.0, 1.0))
        assertTrue(met != null, "the point settles on the curve")
        assertTrue(
            wall.searches - before <= 1 && across.searches - acrossBefore <= 1,
            "${wall.searches - before} and ${across.searches - acrossBefore} searches",
        )
    }

    /**
     * A point of where two spline walls cross, sought in a plane a step on from one known, as a walk along their curve
     * seeks its next: Newton's steps follow each wall from where the known point lies on it, and each wall's whole
     * spread is searched once at most. Every step searched both walls whole, a tenth of MiniSB's collision search.
     */
    @Test
    fun aPointSoughtInAPlaneBesideOneKnownSearchesEachWallWholeOnce() {
        val (wall, across) = crossing()
        val meeting = Meeting(wall, across)
        val known = checkNotNull(meeting.nearest(Vec3(6.0, 4.0, 1.0)))
        val heading = meeting.tangentAt(known, Vec3.X)
        val (before, acrossBefore) = wall.searches to across.searches
        val next = meeting.projection(known + heading * STEP, heading, known)
        assertTrue(next != null, "the point settles on the curve")
        assertTrue(abs(wall.signedDistance(next)) + abs(across.signedDistance(next)) <= ON, "$next lies on both walls")
        assertTrue(abs(((next - known) dot heading) - STEP) <= ON, "$next lies in the plane a step on")
        assertTrue(
            wall.searches - before <= 1 && across.searches - acrossBefore <= 1,
            "${wall.searches - before} and ${across.searches - acrossBefore} searches",
        )
    }

    /**
     * Where a circle crosses a spline wall, its roots are found point after point beside the last: a point within a
     * hundred tolerances of the wall is found from the last one's nearest, not over the wall's whole spread.
     */
    @Test
    fun aCircleCrossingAWallSearchesItWholeFewTimes() {
        val wall = wall()
        val circle = Circle(Frame(Vec3(6.0, 6.0, 0.0), Vec3.X, Vec3.Z), 3.0)
        val before = wall.searches
        val met = curveSurfaceContact(circle, 0.0, 2 * PI, wall, Tolerance.DEFAULT)
        val searched = wall.searches - before
        assertTrue(met.parameters.size == 2, "the circle crosses the wall twice: ${met.parameters}")
        assertTrue(searched <= MOST_ALONG, "$searched searches of the whole wall along the circle")
    }

    private companion object {
        const val PIECES = 6
        const val POINTS = 5
        const val MOST_ALONG = 70
        const val STEP = 0.5
        const val ON = 1e-9
    }
}
