package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.SlotEnd
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SlotEndTest {
    private val origin = Vec2(0.0, 0.0)
    private val start = Vec2(6.0, 0.0)
    private val end = Vec2(5.0, 0.0)
    private val shape = ProfileLoop.Path(
        start,
        listOf(
            Segment.ArcTo(Vec2(0.0, 6.0), origin, true),
            Segment.ArcTo(Vec2(0.0, 4.0), Vec2(0.0, 5.0), true),
            Segment.ArcTo(Vec2(4.0, 0.0), origin, false),
            Segment.ArcTo(start, end, true),
        ),
    )
    private val height = 3.0
    private val step = 0.5
    private val plate = Profile(ProfileLoop.Round(origin, 9.0), listOf(shape))
    private val body = Solids.extrude(plate, Frame.WORLD, height, "plate").orThrow()
    private val selected = body.faces.single { (it.surface as? Cylinder)?.frame?.origin?.x == end.x }

    @Test
    fun eitherDirectionAddsOnlyTheTwoShouldersAtThePickedEnd() {
        val original = checkedProperties(body).volume
        val radius = assertIs<Cylinder>(selected.surface).radius
        for (distance in listOf(step, -step)) {
            val result = Shells.moveFace(body, selected.name, distance).orThrow()
            val volume = checkedProperties(result).volume
            val gain = PI * height * distance * (2 * radius - distance) / 2
            assertNear(gain, volume - original)
            val face = assertNotNull(result.faceCalled(selected.name))
            assertNear(radius - distance, assertIs<Cylinder>(face.surface).radius)
            assertEquals(body.faces.size + 2, result.faces.size)
            for (wall in body.faces.filter { it !== selected && it.surface is Cylinder }) {
                assertSame(wall, result.faceCalled(wall.name))
            }
        }
        val slot = SlotEnd(body, Tolerance.DEFAULT)
        assertNull(slot.moved(selected, radius))
        assertNull(slot.moved(selected, 0.0))
        assertNull(slot.moved(body.faces.single { (it.surface as? Cylinder)?.radius == 6.0 }, step))
    }

    @Test
    fun onlyTheFourNeighboursOfTheEndAreVisited() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 * it), "far$it").faces }
            val model = Body(body.faces + far)
            var seen = 0
            val slot = SlotEnd(model, Tolerance.DEFAULT) { edge ->
                assertTrue(edge in selected.edges)
                seen++
                model.facesOn(edge)
            }
            val result = assertNotNull(slot.moved(selected, step))
            assertSame(far.last(), result.faceCalled(far.last().name))
            return seen
        }
        assertEquals(4, visits(10))
        assertEquals(4, visits(1000))
    }
}
