package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Bores
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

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

    /**
     * Each step of a drag of the wall a pocket breaks through moves it on the block filled once: the pocket, 15 deep
     * along y on (3, 10), is filled at the first step alone.
     */
    @Test
    fun aPocketIsFilledOnceForEveryStepOfADrag() {
        val across = Frame(Vec3(3.0, -1.0, 10.0), Vec3(0.0, 0.0, 1.0), Vec3(1.0, 0.0, 0.0))
        val pocketed = Booleans.subtract(
            Solids.box(Vec3(40.0, 30.0, 20.0), "block").orThrow(),
            Solids.cylinder(RADIUS, 16.0, "pocket", across).orThrow(),
        ).orThrow()
        val before = MoveWork.readied
        val first = assertNotNull(Bores.filled(pocketed, wall, Tolerance.DEFAULT), "the pocket beside the wall fills")
        assertEquals(1, MoveWork.readied - before, "filled at the first step")
        val again = Bores.filled(pocketed, wall, Tolerance.DEFAULT)
        assertEquals(1, MoveWork.readied - before, "and not again at the next")
        assertSame(first, again, "the block filled at the first step, kept for the next")
    }

    private companion object {
        const val RADIUS = 4.0
    }
}
