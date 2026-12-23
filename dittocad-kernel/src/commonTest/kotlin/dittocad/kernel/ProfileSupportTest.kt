package dittocad.kernel

import dittocad.kernel.construct.ExtrudedSteps
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetSurface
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

class ProfileSupportTest {
    private val height = 2.0
    private val radius = 5.0
    private val distance = 0.25
    private val fit = Tolerance.DEFAULT

    private fun blank(): Body {
        val start = Vec2(0.0, 0.0)
        val tip = Vec2(radius, 0.0)
        val points = listOf(Vec3.ZERO, Vec3.X, Vec3(4.0, -1.0, 0.0), Vec3.X * radius)
        val knots = List(points.size) { 0.0 } + List(points.size) { 1.0 }
        val outline = listOf(
            Segment.CurveTo(tip, BSplineCurve(3, knots, points)),
            Segment.ArcTo(Vec2(0.0, radius), start, true),
            Segment.LineTo(Vec2(-2.0, radius)),
            Segment.LineTo(Vec2(-2.0, -1.0)),
            Segment.LineTo(Vec2(-1.0, -1.0)),
            Segment.ArcTo(start, Vec2(0.0, -1.0), false),
        )
        return Solids.extrude(Profile(ProfileLoop.Path(start, outline)), Frame.WORLD, height, "wheel").orThrow()
    }

    @Test
    fun theMovedSplineStopsOnTheCylinderAndLeavesOneStepAtTheSmoothEnd() {
        val part = blank()
        val picked = part.faces.single { it.surface is BSplineSurface }
        val tip = part.faces.single { (it.surface as? Cylinder)?.radius == radius }
        val moved = Shells.moveFace(part, picked.name, distance).orThrow()
        val flank = assertNotNull(moved.faceCalled(picked.name))
        val wall = assertNotNull(moved.faceCalled(tip.name))
        val edge = flank.edges.single { it in wall.edges }
        assertTrue(flank.surface is OffsetSurface)
        assertTrue(checkedProperties(moved).volume > checkedProperties(part).volume)
        assertEquals(part.faces.size + 1, moved.faces.size)
        assertNear(radius, Frame.WORLD.offAxis(edge.midpoint))
        assertTrue(edge.midpoint.y < 0.0)
        assertNear(height, edge.startVertex.position.distanceTo(edge.endVertex.position))
        assertNull(ExtrudedSteps(part, picked, fit).supported(-distance))
    }

    @Test
    fun theSearchReadsOnlyTheFlankAndItsEnds() {
        val part = blank()
        val picked = part.faces.single { it.surface is BSplineSurface }
        fun reads(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val change = ExtrudedSteps(group, picked, fit) { edge -> group.facesOn(edge).also { seen++ } }
            val made = assertNotNull(change.supported(distance))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        assertEquals(reads(10), reads(1000))
    }
}
