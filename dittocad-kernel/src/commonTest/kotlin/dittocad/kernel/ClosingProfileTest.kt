package dittocad.kernel

import dittocad.kernel.construct.ExtrudedSteps
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ClosingProfileTest {
    private val height = 2.0
    private val slope = 1.5
    private val fit = Tolerance.DEFAULT
    private val distance = -3.0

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
    fun aProfileClosesBetweenItsEndNormals() {
        val part = blank()
        val picked = part.faces.single { it.surface is BSplineSurface }
        val step = ExtrudedSteps(part, picked, fit)
        val closed = assertNotNull(step.moved(distance))
        assertTrue(closed.faces.all { it.surface is Plane })
        val lost = checkedProperties(part).volume - checkedProperties(closed).volume
        assertNear(height * (1.0 / slope + 2.0 * slope / 3), lost, fit.linear * height)
        assertNull(step.moved(-1.0))
    }

    @Test
    fun distantPartsKeepTheirFaces() {
        val part = blank()
        val picked = part.faces.single { it.surface is BSplineSurface }
        fun reads(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val step = ExtrudedSteps(group, picked, fit) { edge -> group.facesOn(edge).also { seen++ } }
            val made = assertNotNull(step.moved(distance))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        assertEquals(reads(10), reads(1000))
    }
}
