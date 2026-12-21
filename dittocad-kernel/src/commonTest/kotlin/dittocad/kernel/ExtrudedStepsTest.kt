package dittocad.kernel

import dittocad.kernel.construct.ExtrudedSteps
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ExtrudedStepsTest {
    private val height = 2.0
    private val slope = 0.5
    private val fit = Tolerance.DEFAULT
    private val distance = 0.25

    private fun blank(): Body {
        val start = Vec2(-1.0, 0.0)
        val end = Vec2(1.0, 0.0)
        val points = listOf(-Vec3.X, -Vec3.Y * slope, Vec3.X)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val outline = listOf(
            Segment.CurveTo(end, BSplineCurve(2, knots, points)),
            Segment.LineTo(Vec2(3.0, 2 * slope)),
            Segment.LineTo(Vec2(-3.0, 2 * slope)),
            Segment.LineTo(start),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, outline)), Frame.WORLD, height, "bow").orThrow()
    }

    @Test
    fun afterTheWallPassesThroughTheBlankOnlyTheTwoSidesRemain() {
        val part = blank()
        val picked = part.faces.single { it.surface is BSplineSurface }
        val step = ExtrudedSteps(part, picked, fit)
        val cut = assertNotNull(step.moved(-1.5))
        assertNull(cut.faceCalled(picked.name))
        // Each end is a triangle of height one, spanning from the cut's normal at x = 0.5 to x = 3.
        assertNear(height * 2.5, checkedProperties(cut).volume)
        assertEquals(2, cut.shells.size)
    }

    @Test
    fun offsetAreaUsesLengthAndTurningAngle() {
        val part = blank()
        val picked = part.faces.single { it.surface is BSplineSurface }
        val step = ExtrudedSteps(part, picked, fit)
        val length = sqrt(1 + slope * slope) + asinh(slope) / slope
        val expected = height * (distance * length + distance * distance * atan(slope))
        val raised = assertNotNull(step.moved(distance))
        val delta = checkedProperties(raised).volume - checkedProperties(part).volume
        assertTrue(raised.faceCalled(picked.name)?.surface is OffsetSurface)
        assertNear(expected, delta, fit.linear * length * height)
        assertNull(step.moved(-2 / slope))
    }

    @Test
    fun onlyTheEndFacesAreAskedFor() {
        val part = blank()
        val picked = part.faces.single { it.surface is BSplineSurface }
        fun reads(count: Int, by: Double): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val change = ExtrudedSteps(group, picked, fit) { edge -> group.facesOn(edge).also { seen++ } }
            val made = assertNotNull(change.moved(by))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        listOf(distance, -1.5).forEach { by ->
            assertEquals(2, reads(10, by))
            assertEquals(2, reads(1000, by))
        }
    }
}
