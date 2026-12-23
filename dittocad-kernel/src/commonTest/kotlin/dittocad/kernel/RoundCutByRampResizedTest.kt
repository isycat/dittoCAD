package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A floor that runs smoothly up into a ramp, a wall across both, and the wall's foot rounded along the floor: the ramp
 * rises through the round and cuts it off, so the round's rail on the floor ends on the edge the floor and the ramp
 * touch along. Resized, that corner slides along that edge, which stays: the part comes out as built at that radius.
 */
class RoundCutByRampResizedTest {
    private fun part(radius: Double): Body {
        val floor = box(50.0, 30.0, 5.0, Vec3(-25.0, -10.0, -5.0), "floor")
        val rise = RAMP - sqrt(RAMP * RAMP - 25.0 * 25.0)
        val hollow = cylinder(RAMP, 32.0, Frame(Vec3(0.0, -11.0, RAMP), Vec3.Z, Vec3.X), "ramp")
        val ramp = Booleans.subtract(box(25.0, 30.0, rise + 1.0, Vec3(0.0, -10.0, 0.0), "under"), hollow).orThrow()
        // The wall stands a little askew of the edge the floor and the ramp touch along, so the round's rail crosses it aslant.
        val along = Vec3(cos(ASKEW), sin(ASKEW), 0.0)
        val across = Vec3(-sin(ASKEW), cos(ASKEW), 0.0)
        val wall = Solids.box(Vec3(40.0, 4.0, 15.0), "wall", Frame(along * -20.0 - across * 4.0, along, across)).orThrow()
        val bare = Booleans.union(Booleans.union(floor, ramp).orThrow(), wall).orThrow()
        val ball = cylinder(radius, 44.0, Frame(along * -22.0 + across * radius + Vec3.Z * radius, across, Vec3.Z), "foot")
        val block = Solids.box(Vec3(40.0, radius, radius), "fill", Frame(along * -20.0, along, across)).orThrow()
        return Booleans.union(bare, Booleans.subtract(block, ball).orThrow()).orThrow()
    }

    private fun footOf(body: Body) = body.faces.filter { it.name.value.startsWith("foot") }.mapTo(LinkedHashSet()) { it.name }

    @Test
    fun theResizedPartIsThePartBuiltAtThatRadius() {
        val body = part(FOOT)
        assertEquals(1, footOf(body).size, "one round")
        listOf(FOOT * 0.75, FOOT * 1.25).forEach { radius ->
            val resized = Rounds.resize(body, footOf(body), radius, alone = true).orThrow()
            assertNear(checkedProperties(part(radius)).volume, checkedProperties(resized).volume, 1e-9, "at $radius")
            assertEquals(body.faces.size, resized.faces.size, "no face more or fewer at $radius")
        }
    }

    private companion object {
        const val RAMP = 3000.0
        const val FOOT = 2.0
        const val ASKEW = 0.02
    }
}
