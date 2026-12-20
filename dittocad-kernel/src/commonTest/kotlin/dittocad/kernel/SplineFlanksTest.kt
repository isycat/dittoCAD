package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SplineFlanks
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SplineFlanksTest {
    private fun blank(): Body {
        val root = Vec2(1.0, -0.5)
        val bottom = Vec2(RADIUS, 0.0)
        val top = Vec2(0.0, RADIUS)
        val far = Vec2(-0.5, 1.0)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        fun flank(a: Vec2, control: Vec2, b: Vec2): Segment {
            val points = listOf(a, control, b).map { Vec3(it.x, it.y, 0.0) }
            return Segment.CurveTo(b, BSplineCurve(2, knots, points))
        }
        val sides = listOf(
            flank(root, Vec2(2.0, 0.0), bottom),
            Segment.ArcTo(top, Vec2(0.0, 0.0), true),
            flank(top, Vec2(0.0, 2.0), far),
            Segment.LineTo(root),
        )
        val profile = Profile(ProfileLoop.Path(root, sides))
        return Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HEIGHT, "tooth").orThrow()
    }

    @Test
    fun onlyTheMissingStripExtendsEachFlank() {
        val original = blank()
        val tip = original.faces.single { it.surface is Cylinder }
        val result = Shells.moveFace(original, tip.name, DISTANCE).orThrow()
        val radius = RADIUS + DISTANCE
        val expected = HEIGHT * PI * (radius * radius - RADIUS * RADIUS) / 4
        assertNear(expected, checkedProperties(result).volume - checkedProperties(original).volume)
        assertEquals(radius, (assertNotNull(result.faceCalled(tip.name)).surface as Cylinder).radius)
        assertEquals(original.faces.size + 2, result.faces.size)
        tip.edges.filter { it.curve is Line }.forEach { seam ->
            val flank = original.facesOn(seam).single { it.surface is BSplineSurface }
            assertSame(flank, result.faceCalled(flank.name))
            val strip = result.facesOn(seam).single { it !== flank }
            assertTrue(strip.surface is Plane)
            assertNear(flank.normalAtMiddleOf(seam), strip.normalAtMiddleOf(seam), Tolerance.DEFAULT.angular)
        }
        assertNull(SplineFlanks(original, Tolerance.DEFAULT).raised(tip.name, -DISTANCE))
    }

    @Test
    fun onlyTheRimAsksForNeighbours() {
        val original = blank()
        val tip = original.faces.single { it.surface is Cylinder }
        val single = Shells.moveFace(original, tip.name, DISTANCE).orThrow()
        val expected = assertNotNull(single.faceCalled(tip.name))
        for (count in listOf(10, 1000)) {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(original.faces + far)
            var seen = 0
            val change = SplineFlanks(model, Tolerance.DEFAULT) {
                seen++
                model.facesOn(it)
            }
            val moved = assertNotNull(change.raised(tip.name, DISTANCE))
            val cap = assertNotNull(moved.faceCalled(tip.name))
            assertEquals(tip.edges.size, seen)
            assertSame(far.last(), moved.faceCalled(far.last().name))
            assertEquals(expected.surface, cap.surface)
            assertEquals(expected.edges.map { it.midpoint }, cap.edges.map { it.midpoint })
        }
    }

    private companion object {
        const val RADIUS = 4.0
        const val HEIGHT = 3.0
        const val DISTANCE = 0.5
    }
}
