package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.ShaftSlot
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.atan2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ShaftSlotTest {
    private val radius = 5.0
    private val neck = 4.75
    private val width = 3.0
    private val from = -2.0
    private val length = 9.0
    private val angle = 2 * atan2(3.0, 4.0)
    private val depth = 0.5

    private fun blank(): Body {
        val start = Vec2(4.0, -3.0)
        val sides = listOf(
            Segment.ArcTo(Vec2(4.0, 3.0), Vec2(0.0, 0.0), true),
            Segment.ArcTo(Vec2(4.2, 4.4), Vec2(4.8, 3.6), false),
            Segment.ArcTo(Vec2(4.2, -4.4), Vec2(0.0, 0.0), true),
            Segment.ArcTo(start, Vec2(4.8, -3.6), false),
        )
        val wheel = Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame.WORLD, width, "wheel").orThrow()
        val shaft = cylinder(neck, length, Frame(Vec3.Z * from, Vec3.Y, -Vec3.X), "shaft")
        return Booleans.union(wheel, shaft).orThrow()
    }

    private fun floor(body: Body) = body.faces.single { (it.surface as? Cylinder)?.radius == radius }

    @Test
    fun aGrooveBelowBothShouldersReachesBothEndsOfTheShaft() {
        val body = blank()
        val name = floor(body).name
        val moved = Shells.moveFace(body, name, -depth).orThrow()
        val bottom = radius - depth
        val wheel = width * (radius * radius - bottom * bottom)
        val shaft = (length - width) * (neck * neck - bottom * bottom)
        val loss = (wheel + shaft) * angle / 2
        assertNear(loss, checkedProperties(body).volume - checkedProperties(moved).volume)
        val face = assertNotNull(moved.faceCalled(name))
        assertNear(bottom, (face.surface as Cylinder).radius)
        assertNear(from, face.bounds.min.z)
        assertNear(from + length, face.bounds.max.z)
        assertNull(ShaftSlot(body, floor(body), Tolerance.DEFAULT).tool(neck - radius))
    }

    @Test
    fun theEndSearchStaysOnTheTwoShoulders() {
        val body = blank()
        val face = floor(body)
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(body.faces + others)
            var seen = 0
            val slot = ShaftSlot(model, face, Tolerance.DEFAULT) { edge ->
                seen++
                model.facesOn(edge)
            }
            val tool = assertNotNull(slot.tool(-depth))
            val bottom = radius - depth
            assertNear(angle * length * (radius * radius - bottom * bottom) / 2, checkedProperties(tool).volume)
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}
