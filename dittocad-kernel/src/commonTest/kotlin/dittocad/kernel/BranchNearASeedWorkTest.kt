package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Whether a branch through a touching point passes near a place is told from the traced part's stored chords, for a place
 * well off it and for one on it: the search for where two fillets' tubes meet asks it of every seed it finds, and each
 * asked for the nearest point on the branch, worked from both its surfaces at every step.
 */
class BranchNearASeedWorkTest {
    /** An upright of radius 2 touching the side y = 0 along x = 9.3, and a rim's round of radius 3 touching that side. */
    private val branch = assertIs<SurfaceIntersection.Curves>(
        intersect(
            Cylinder(Frame(Vec3(9.3, 2.0, 0.0), Vec3.X, Vec3.Y), 2.0),
            Cylinder(Frame(Vec3(-35.0, 3.0, 17.0), Vec3.Y, Vec3.Z), 3.0),
            Tolerance.DEFAULT,
        ),
    ).curves.filterIsInstance<TouchingBranch>().first()

    /** Points along the traced part, clear of the ends the caps take. */
    private val along = (3..7).map { branch.point(branch.span * it / 10) }

    @Test
    fun aPlaceIsToldNearOrFarWithNoFootSought() {
        val out = Vec3(0.0, 0.0, OFF)
        val before = TraceWork.footSteps
        val near = along.map { branch.passesWithin(it, NEAR) }
        val far = along.map { branch.passesWithin(it + out, NEAR) }
        assertEquals(0L, TraceWork.footSteps - before, "steps to feet on the branch")
        assertTrue(near.all { it }, "the branch passes its own points: $near")
        assertTrue(far.none { it }, "the branch is far from points $OFF off: $far")
    }

    private companion object {
        const val NEAR = 0.05
        const val OFF = 20.0
    }
}
