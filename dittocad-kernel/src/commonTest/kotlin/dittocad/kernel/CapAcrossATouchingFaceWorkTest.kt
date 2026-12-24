package dittocad.kernel

import dittocad.kernel.blend.capAcross
import dittocad.kernel.blend.sectionNear
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A blend's round surface and, where it ends, a face that runs on from it smoothly: a wider round written as a
 * B-spline, as a file writes one, that touches the blend's all along one line. The ends of the blend's two contacts lie
 * on that line. No cap crosses the blend between them; searching for one tried 99,740 places in a part's fillet and
 * found none. Counted here are the places searched.
 */
class CapAcrossATouchingFaceWorkTest {
    /** A quarter of a round of [WIDE] about an axis along z through [centre], opening towards x, as a rational B-spline. */
    private fun wide(centre: Vec3): BSplineSurface {
        val spokes = listOf(-1.0, 1.0).map { Vec3(sqrt(0.5), it * sqrt(0.5), 0.0) * WIDE }
        val net = listOf(0.0, LENGTH).map { z ->
            val at = centre + Vec3.Z * z
            listOf(at + spokes[0], at + spokes[0] + spokes[1], at + spokes[1])
        }
        val weights = List(2) { listOf(1.0, sqrt(0.5), 1.0) }
        return BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), net, weights)
    }

    @Test
    fun noCapIsSearchedForWhereTheFaceTouchesTheBlendAtBothEnds() {
        val blend = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), ROUND)
        val third = wide(Vec3(ROUND - WIDE, 0.0, 0.0))
        val ends = listOf(FROM, FROM + APART).map { Vec3(ROUND, 0.0, it) }
        val before = TracingWork.cells
        assertFailsWith<FailureException> { capAcross(Meeting(blend, third), ends.first(), ROUND, Tolerance.DEFAULT, ends) }
        assertEquals(0L, TracingWork.cells - before, "places searched for a cap that is not there")
    }

    @Test
    fun noSectionIsSearchedForBetweenTwoEndsAtOneTouchingPoint() {
        val blend = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), ROUND)
        val end = Vec3(ROUND, 0.0, FROM)
        val before = TracingWork.cells
        assertFailsWith<FailureException> {
            sectionNear(blend, wide(Vec3(ROUND - WIDE, 0.0, 0.0)), end, ROUND, Tolerance.DEFAULT, listOf(end, end))
        }
        assertEquals(0L, TracingWork.cells - before, "places searched for a section with no length")
    }

    @Test
    fun twoTubesOfOneSizeAreJoinedBetweenThePointsTheyTouchAt() {
        val along = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), ROUND)
        val across = Cylinder(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), ROUND)
        val ends = listOf(-ROUND, ROUND).map { Vec3(0.0, it, 0.0) }
        val section = sectionNear(along, across, ends.first(), ROUND, Tolerance.DEFAULT, ends)
        ends.forEach { assertTrue(section.point(section.parameter(it)).distanceTo(it) <= Tolerance.DEFAULT.linear, "misses $it") }
    }

    private companion object {
        const val ROUND = 0.3
        const val WIDE = 0.8
        const val LENGTH = 1.0
        const val FROM = 0.4
        const val APART = 0.03
    }
}
