package dittocad.kernel

import dittocad.kernel.blend.crossingSpan
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.leg
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A fillet's ball whose centres run along a loop through a touching point, as beside an upright that narrows to nothing
 * inside a round, rolls along only one way of the loop, cut where it turns back. The fillet's contact with a face is
 * then searched for where it crosses the next face only as far as that cut path runs: the path has nothing past its cut.
 */
class ContactAlongCutBranchTest {
    private val tolerance = Tolerance.DEFAULT

    /** An upright of radius 2 touching the side y = 0 along x = 9.3, and a rim's round of radius 3 touching that side. */
    private val upright = Cylinder(Frame(Vec3(9.3, 2.0, 0.0), Vec3.X, Vec3.Y), 2.0)
    private val rim = Cylinder(Frame(Vec3(-35.0, 3.0, 17.0), Vec3.Y, Vec3.Z), 3.0)

    private fun loop(): TouchingBranch {
        val met = intersect(upright, rim, tolerance)
        assertTrue(met is SurfaceIntersection.Curves, "the cylinders meet: $met")
        return met.curves.first() as TouchingBranch
    }

    @Test
    fun aContactAlongABranchCutShortIsSearchedNoFurtherThanTheCut() {
        val whole = loop()
        val cut = assertNotNull(whole.leg({ true }) { it.span / 2 })
        assertTrue(cut.span < whole.span, "the branch is cut short of coming back: ${cut.span} of ${whole.span}")
        val contact = ContactCurve(cut, upright)
        listOf(0.0, cut.span / 2, cut.span).forEach { at ->
            val (from, to) = crossingSpan(contact, contact.point(at), size = 1.0)
            assertTrue(from >= 0.0 && to <= cut.span, "searched from $from to $to of a path from 0 to ${cut.span}")
            assertTrue(from <= at && at <= to, "the search holds the point it starts from: $at in $from..$to")
        }
    }
}
