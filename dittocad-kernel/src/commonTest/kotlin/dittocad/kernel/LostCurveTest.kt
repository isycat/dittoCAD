package dittocad.kernel

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.lost
import dittocad.kernel.geometry.nearest
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.numbers.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A curve where two surfaces meet that cannot be followed says why. Every such failure said the surfaces touch rather
 * than cross, which was not so where a file's curve was lost at the border of its surface, the two crossing squarely.
 */
class LostCurveTest {
    private val floor = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y))
    private val how = Message.of("no step along it was proven")

    private fun lostAt(meeting: Meeting, near: Vec3) = assertFailsWith<FailureException> { meeting.lost(near, how) }.failure

    @Test
    fun aCurveLostWhereItsSurfacesCrossSaysAtWhatAngleAndHow() {
        val failure = lostAt(Meeting(floor, Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z))), Vec3(3.0, 0.0, 0.0))
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failure.kind)
        assertEquals("the curve where two surfaces cross at 90° was lost: no step along it was proven", failure.message)
        assertEquals(listOf(Vec3(3.0, 0.0, 0.0)), failure.at)
    }

    @Test
    fun aCurveLostWhereItsSurfacesTouchSaysThatIsNotBuilt() {
        val failure = lostAt(Meeting(floor, Sphere(Frame(Vec3(0.0, 0.0, 5.0), Vec3.X, Vec3.Y), 5.0)), Vec3.ZERO)
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, failure.kind)
        assertTrue("touch rather than cross" in failure.message, failure.message)
    }

    /** Where two surfaces lie along each other no step leads to a curve, and none is found: a flat face a file writes as a B-spline, on a plane. */
    @Test
    fun surfacesThatLieAlongEachOtherHaveNoNearestPointOfACurve() {
        val corners = listOf(listOf(Vec3.ZERO, Vec3(0.0, 4.0, 0.0)), listOf(Vec3(4.0, 0.0, 0.0), Vec3(4.0, 4.0, 0.0)))
        val flat = BSplineSurface(1, 1, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0), corners)
        listOf(Vec3(1.0, 2.0, 0.0), Vec3(1.0, 2.0, 1.0)).forEach { assertNull(Meeting(flat, floor).nearest(it), "the nearest to $it") }
    }
}
