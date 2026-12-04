package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.CurveContactWork
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A line along one side of a wall, the wall's other side an offset of the first, is shown clear of the offset by the
 * offset's own pieces, each moved along its normal: it is asked its distance from it nowhere along the way, and a line
 * through the wall meets it where it crosses, found on the offset's pieces with no distance asked either.
 */
class OffsetWallLineTest {
    private val wall = OffsetSurface(sheet(), -THICKNESS)

    private fun sheet(): BSplineSurface {
        val knots = List(4) { 0.0 } + (1 until SPANS).map(Int::toDouble) + List(4) { SPANS.toDouble() }
        val net = (0 until SPANS + 3).map { i ->
            (0 until SPANS + 3).map { j -> Vec3(i * SPAN, j * SPAN, sin(i * SPAN) * WAVE) }
        }
        return BSplineSurface(3, 3, knots, knots, net)
    }

    @Test
    fun aLineAlongTheWallsOtherSideAsksNoDistances() {
        val along = Line(Vec3(1.0, 2.0, ABOVE), Vec3(1.0, 0.0, 0.0))
        val before = CurveContactWork.distances
        val met = curveSurfaceContact(along, 0.0, LENGTH, wall, Tolerance.DEFAULT).parameters
        val distances = CurveContactWork.distances - before
        assertEquals(emptyList(), met, "a line along the other side meets the offset nowhere")
        assertTrue(distances <= ALONG, "$distances distances asked along $LENGTH mm")
    }

    @Test
    fun aLineThroughTheWallMeetsItWhereItCrosses() {
        val through = Line(Vec3(3.3, 2.7, ABOVE), Vec3(0.0, 0.0, -1.0))
        val before = CurveContactWork.distances
        val met = curveSurfaceContact(through, 0.0, 2 * THICKNESS + ABOVE, wall, Tolerance.DEFAULT).parameters
        assertEquals(0L, CurveContactWork.distances - before, "distances asked crossing the wall")
        val crossing = through.point(met.single())
        val foot = wall.point(wall.parameters(crossing))
        assertTrue(crossing.distanceTo(foot) <= Tolerance.DEFAULT.linear, "$crossing lies on the wall")
        assertTrue(crossing.z < -THICKNESS / 2, "$crossing on the offset, not the base")
        assertTrue(Vec2(crossing.x, crossing.y).distanceTo(Vec2(3.3, 2.7)) <= 1e-12)
    }

    @Test
    fun aSlantedLineMeetsTheWallOnceWithNoDistancesAsked() {
        val slanted = Line(Vec3(1.5, 1.2, ABOVE), Vec3(0.8, 0.5, -1.0))
        val before = CurveContactWork.distances
        val met = curveSurfaceContact(slanted, 0.0, 2 * THICKNESS + ABOVE, wall, Tolerance.DEFAULT).parameters
        assertEquals(0L, CurveContactWork.distances - before, "distances asked crossing the wall")
        val crossing = slanted.point(met.single())
        assertTrue(crossing.distanceTo(wall.point(wall.parameters(crossing))) <= Tolerance.DEFAULT.linear)
    }

    private companion object {
        const val SPANS = 8
        const val SPAN = 1.0
        const val WAVE = 0.1
        const val THICKNESS = 2.0
        const val ABOVE = 0.3
        const val LENGTH = 6.0

        /** None: 53 when the base's search, less the thickness, showed nothing clear. */
        const val ALONG = 0L
    }
}
