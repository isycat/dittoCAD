package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.fittedPin
import dittocad.kernel.boolean.touchAtBore
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PinInBoreTest {
    private val still = Transform.IDENTITY
    private val placed = Transform.translation(Vec3(4.0, 4.0, 1.0))
    private val pin = Solids.cylinder(2.0, 4.0, "pin").orThrow()

    private fun holder(count: Int): Body {
        val holes = List(count) { ProfileLoop.Round(Vec2(4.0 + 8.0 * it, 4.0), 2.0) }
        val outline = Profile.rectangle(8.0 * count, 8.0).outer
        return Solids.extrude(Profile(outline, holes), Frame.WORLD, 6.0, "plate").orThrow()
    }

    @Test
    fun aPinInAHoleJustTouchesInEitherOrder() {
        val plate = holder(1)
        assertTrue(touchAtBore(pin, placed, plate, still))
        assertTrue(touchAtBore(plate, still, pin, placed))
        assertTrue(Booleans.intersect(pin.transformed(placed), plate).orThrow().isEmpty)
        val flush = Solids.cylinder(2.0, 6.0, "flush", Frame(Vec3(4.0, 4.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        assertTrue(touchAtBore(plate, placed, flush, placed))
        assertTrue(Booleans.intersect(plate, flush).orThrow().isEmpty)
    }

    @Test
    fun theBoreCannotHideMaterialInsideThePin() {
        val plate = holder(1)
        val island = Solids.cylinder(0.5, 1.0, "post", Frame(Vec3(4.0, 4.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val obstructed = Body(plate.faces + island.faces)
        assertFalse(touchAtBore(obstructed, still, pin, placed))
        assertFalse(Booleans.intersect(pin.transformed(placed), obstructed).orThrow().isEmpty)
        assertFalse(touchAtBore(plate, still, pin, Transform.translation(Vec3(4.000001, 4.0, 1.0))))
        assertFalse(touchAtBore(plate, still, Solids.cylinder(2.000001, 4.0, "large").orThrow(), placed))
        assertFalse(touchAtBore(pin, still, pin, still))
    }

    @Test
    fun extraHolesCostNoExtraFaceChecks() {
        val counts = listOf(10, 1000).map { count ->
            var seen = 0
            assertTrue(fittedPin(pin, placed, holder(count), still) { seen++ })
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
