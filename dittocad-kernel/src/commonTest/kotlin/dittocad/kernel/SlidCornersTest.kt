package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.SlidCorners
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class SlidCornersTest {
    private fun tooth(): Body {
        val start = Vec2(5.0, 0.0)
        val sides = listOf(
            Segment.ArcTo(Vec2(3.0, 4.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(0.0, 8.0)),
            Segment.LineTo(Vec2(-3.0, 4.0)),
            Segment.ArcTo(Vec2(-5.0, 0.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(start),
        )
        val profile = Profile(ProfileLoop.Path(start, sides))
        val blank = Solids.extrude(profile, Frame.WORLD, 7.0, "bar").orThrow()
        val outline = Profile.polygon(listOf(Vec2(0.0, -1.0), Vec2(4.0, -1.0), Vec2(13.0, 8.0), Vec2(0.0, 8.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val tool = Solids.revolve(outline, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "tool").orThrow()
        return Booleans.intersect(blank, tool).orThrow()
    }

    @Test
    fun aRecedingConeExposesTheCylinderBetweenBothWalls() {
        val body = tooth()
        val seed = body.faces.single { it.surface is Cone }
        val cylinderNames = body.faces.filter { it.surface is Cylinder }.map { it.name }
        assertEquals(2, cylinderNames.size)
        val result = Shells.moveFace(body, seed.name, -1.0 / sqrt(2.0)).orThrow()
        val end = assertNotNull(result.faceCalled(seed.name))
        assertNear(seed.bounds.minZ + 1.0, end.bounds.minZ)
        // The tooth's cross-section is the kite above the axis less the sector between the two rails.
        val section = 24.0 - 25.0 * asin(3.0 / 5.0)
        assertNear(body.properties.volume - section, checkedProperties(result).volume)
        val floor = result.faces.single { it.surface is Cylinder }
        cylinderNames.forEach { assertSame(floor, result.faceNamed(it)) }
        assertNull(SlidCorners(body, seed, Tolerance.DEFAULT).moved(-4.0))
    }

    @Test
    fun theConeReadsOnlyTheRailsAtItsRim() {
        val body = tooth()
        val seed = body.faces.single { it.surface is Cone }
        val single = Shells.moveFace(body, seed.name, -0.5).orThrow()
        val expected = assertNotNull(single.faceCalled(seed.name))
        for (count in listOf(10, 1000)) {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(body.faces + far)
            var seen = 0
            val change = SlidCorners(model, seed, Tolerance.DEFAULT) {
                seen++
                model.edgesEnding(it)
            }
            val moved = assertNotNull(change.moved(-0.5))
            val cap = assertNotNull(moved.faceCalled(seed.name))
            assertEquals(seed.edges.size, seen)
            assertSame(far.last(), moved.faceCalled(far.last().name))
            assertEquals(expected.surface, cap.surface)
            assertEquals(expected.edges.map { it.midpoint }, cap.edges.map { it.midpoint })
        }
    }
}
