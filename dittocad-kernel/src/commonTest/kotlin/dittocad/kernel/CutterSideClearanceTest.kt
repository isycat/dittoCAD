package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.CurveContactWork
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet's cutter between a floor and an upright round, ruled between where its ball touches each, round a quarter
 * of the round: a long straight edge of the part is asked where it meets it only where it comes near it. Each point of
 * a ball's contact lies the ball's distance off its centre's path, and that changes along the path by no more than the
 * path moves, so the contacts lie in boxes; with none, a fillet on a corner of a part was asked about every edge along
 * all its length, each place a search (Wabeco's corner, twenty thousand searches for one fillet).
 */
class CutterSideClearanceTest {
    private val upright = Cylinder(Frame.WORLD, UPRIGHT)
    private val centres = Circle(Frame(Vec3(0.0, 0.0, BALL), Vec3.X, Vec3.Y), UPRIGHT + BALL)
    private val cutter = Ruled(ContactCurve(centres, Plane(Frame.WORLD)), ContactCurve(centres, upright), 0.0..PI / 2)

    @Test
    fun aLongEdgeFarFromTheCutterIsAskedAboutItOnlyNearIt() {
        // Along the floor's far side, square across the quarter's plane: nowhere within a ball of it.
        val edge = Line(Vec3(-LENGTH / 2, -UPRIGHT * 3, BALL / 2), Vec3.X)
        val asked = askedAbout(edge, expected = 0)
        assertTrue(asked <= MOST_ASKED, "a ${LENGTH.toInt()} mm edge was asked about the cutter $asked times")
    }

    @Test
    fun aLongEdgeAcrossTheCutterMeetsItOnceAndIsAskedOnlyNearIt() {
        // Through the quarter's middle, out from the round's axis, half a ball up: in through the cutter once.
        val out = Vec3(1.0, 1.0, 0.0).normalized()
        val edge = Line(out * (-LENGTH / 2) + Vec3(0.0, 0.0, BALL / 2), out)
        val asked = askedAbout(edge, expected = 1)
        assertTrue(asked <= MOST_ASKED, "a ${LENGTH.toInt()} mm edge was asked about the cutter $asked times")
    }

    private fun askedAbout(edge: Line, expected: Int): Long {
        val before = CurveContactWork.distances
        val met = curveSurfaceContact(edge, 0.0, LENGTH, cutter, Tolerance.DEFAULT)
        assertEquals(expected, met.parameters.size, "where the edge meets the cutter")
        return CurveContactWork.distances - before
    }

    private companion object {
        const val UPRIGHT = 9.0
        const val BALL = 0.5
        const val LENGTH = 300.0

        /** Asked at every place sampled along it, 2482 and 4183 times; only near the cutter, none and 69. */
        const val MOST_ASKED = 100L
    }
}
