package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RimSections
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.stepFace
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RimSectionsTest {
    private fun oblique(): Body {
        val start = Vec2(-2.0, -2.0)
        val sides = listOf(
            Segment.LineTo(Vec2(2.0, -2.0)),
            Segment.LineTo(Vec2(2.0, 0.0)),
            Segment.ArcTo(Vec2(0.0, 2.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(-2.0, 2.0)),
            Segment.LineTo(start),
        )
        val profile = Profile(ProfileLoop.Path(start, sides))
        val blank = Solids.extrude(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 6.0, "bar").orThrow()
        val frame = Frame(Vec3(-4.0, -4.0, 3.0), Vec3(4.0, 0.0, 1.0).normalized(), Vec3.Y)
        val tool = Solids.box(Vec3(10.0, 10.0, 10.0), "tool", frame).orThrow()
        return Booleans.subtract(blank, tool).orThrow()
    }

    @Test
    fun theEndOfTheRoundFollowsTheSlopeBothWays() {
        val body = oblique()
        val seed = body.faces.single { it.surface is Cylinder }
        for (distance in listOf(-0.5, 0.5)) {
            val result = Shells.stepFace(body, seed.name, distance).orThrow()
            val cap = assertNotNull(result.faceCalled(seed.name))
            val radius = 2.0 + distance
            // The height above the quarter annulus is 4 + x/4.
            val volume = PI * (radius * radius - 4.0) + (radius * radius * radius - 8.0) / 12
            assertNear(volume, checkedProperties(result).volume - body.properties.volume)
            assertEquals(body.faces.size + 2, result.faces.size)
            assertEquals(radius, (cap.surface as Cylinder).radius)
            assertTrue(cap.edges.any { it.curve is Ellipse })
            assertTrue(cap.edges.all { result.facesOn(it).size == 2 })
        }
    }

    @Test
    fun onlyTheRimAsksForNeighbours() {
        val body = oblique()
        val seed = body.faces.single { it.surface is Cylinder }
        val single = Shells.stepFace(body, seed.name, 0.5).orThrow()
        val expected = assertNotNull(single.faceCalled(seed.name))
        for (count in listOf(10, 1000)) {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(body.faces + far)
            var seen = 0
            val change = RimSections(model, seed, Tolerance.DEFAULT) {
                seen++
                model.facesOn(it)
            }
            val moved = assertNotNull(change.moved(0.5))
            val cap = assertNotNull(moved.faceCalled(seed.name))
            assertEquals(seed.edges.size, seen)
            assertSame(far.last(), moved.faceCalled(far.last().name))
            assertEquals(expected.surface, cap.surface)
            assertEquals(expected.edges.map { it.midpoint }, cap.edges.map { it.midpoint })
        }
    }
}
