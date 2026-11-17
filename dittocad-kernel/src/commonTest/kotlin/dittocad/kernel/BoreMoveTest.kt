package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A flat face pushed into a blind hole that lies across the move, and pulled back out of it, leaves the body it was
 * (the door stop's magnet block: its sides pushed 2 mm into the magnet pockets went, and pulled back were refused, "the
 * offsets of the faces round a corner do not meet at one point").
 */
class BoreMoveTest {
    private val upright = Frame(Vec3(5.0, 15.0, 5.0), Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))

    /** A 40 × 30 × 20 block with a hole of radius 4 bored 15 down from its top on (5, 15): 1 from the wall x = 0. */
    private val drilled: Body = Booleans.subtract(
        Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow(),
        Solids.cylinder(RADIUS, 30.0, "hole", upright).orThrow(),
    ).orThrow()

    private val wall = FaceName("block.side3")

    @Test
    fun aWallPulledBackOutOfABlindHoleLeavesTheHoleWhole() {
        val volume = checkedProperties(drilled).volume
        val pushed = Shells.moveFace(drilled, wall, -3.0).orThrow()
        val back = Shells.moveFace(pushed, wall, 3.0).orThrow()
        assertNear(volume, checkedProperties(back).volume, relative = 1e-9, what = "the block it was")
        assertEquals(drilled.faces.map { it.name }.toSet(), back.faces.map { it.name }.toSet(), "the faces it had, under their names")
        assertEquals(1, back.faces.single { it.name == wall }.loops.size, "the wall whole, no notch in it")
    }

    /** The wall pulled only part of the way back still stands in the hole: the notch in it narrower, the hole where it was. */
    @Test
    fun aWallPulledPartOfTheWayBackKeepsANarrowerNotch() {
        val pushed = Shells.moveFace(drilled, wall, -3.0).orThrow()
        val back = Shells.moveFace(pushed, wall, 1.5).orThrow()
        val straight = Shells.moveFace(drilled, wall, -1.5).orThrow()
        assertNear(checkedProperties(straight).volume, checkedProperties(back).volume, relative = 1e-9, what = "as pushed 1.5 at once")
        assertEquals(straight.faces.size, back.faces.size, "the faces of the block pushed 1.5 at once")
    }

    private companion object {
        const val RADIUS = 4.0
    }
}
