package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.knotsKeptLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A thread keeps what it was asked lately as long as it lives, idle or not: one whose work is done for good lets go of
 * all of it, counted in the knots of the curves it kept.
 */
class ForgetLatelyTest {
    @Test
    fun aThreadDoneForGoodKeepsNoKnotOfWhatItTraced() {
        forgetLately()
        val upright = Cylinder(Frame.fromZ(Vec3.ZERO, Vec3.Z), 5.0)
        val across = Cylinder(Frame.fromZ(Vec3(0.0, 1.0, 0.0), Vec3.X), 3.0)
        assertIs<SurfaceIntersection.Curves>(intersect(upright, across, Tolerance.DEFAULT))
        assertTrue(knotsKeptLately() > 0L, "the traced curves are kept for the asks after")
        forgetLately()
        assertEquals(0L, knotsKeptLately())
    }
}
