package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDE = 20.0
private const val HIGH = 10.0
private const val POCKET = 5.0
private const val FLOOR = 4.0

/**
 * A face moved through one it shares no edge with: no two edges of any face cross, every face is whole, and the body
 * was given back with the moved face inside it, its volume counted twice over. So a cup's floor went down through its
 * bottom and on for half a metre (cut bench cup "solid 15.face91").
 */
class PassedThroughTest {
    private val plate = box(WIDE, WIDE, HIGH)

    private fun floorOf(body: Body) = body.faces.single { it.surface is Plane && abs(it.bounds.center.z - FLOOR) < 1e-9 }.name

    /**
     * A pocket with upright walls in one corner of the plate's top, [FLOOR] of the plate left under it: its floor
     * pushed through the bottom opens it, cut by the slab the floor sweeps, whatever the pocket is called. A side of
     * the slab made one face with the wall it runs on from took the slab's name where the wall's came after it, and
     * the cut was then given up.
     */
    @Test
    fun aPocketsFloorPushedThroughThePlateOpensThePocketWhateverItIsCalled() {
        listOf("pocket", "t").forEach { name ->
            val pocketed = Booleans.subtract(plate, box(POCKET, POCKET, HIGH - FLOOR, Vec3(1.0, 1.0, FLOOR), name)).orThrow()
            val through = Shells.moveFace(pocketed, floorOf(pocketed), -(FLOOR + 2.0)).orThrow()
            assertNear(WIDE * WIDE * HIGH - POCKET * POCKET * HIGH, checkedProperties(through).volume, 1e-9, "the plate with $name open:")
            assertEquals(pocketed.faces.size - 1, through.faces.size, "the faces of the plate with $name open")
            val names = pocketed.faces.map { it.name }
            assertTrue(through.faces.all { it.name in names }, "each under a name it had: ${through.faces.map { it.name }}")
        }
    }

    /**
     * A pocket one wall of which leans: the floor goes down to the plate's bottom, and pushed through it opens the
     * pocket, cut by the slab the floor sweeps with its side laid on the leaning wall, which runs on as it leans. The
     * one ray that told the shell's outside from its inside missed the pocket.
     */
    @Test
    fun aLeaningPocketsFloorGoesDownToThePlatesBottomAndOpensThePocketThroughIt() {
        val pocket = Solids.extrude(
            Profile.polygon(listOf(Vec2(1.0, FLOOR), Vec2(1.0 + POCKET, FLOOR), Vec2(2.0 + POCKET, HIGH), Vec2(1.0, HIGH))),
            Frame(Vec3(0.0, 1.0 + POCKET, 0.0), Vec3.X, Vec3.Z),
            POCKET,
            "pocket",
        ).orThrow()
        val pocketed = Booleans.subtract(plate, pocket).orThrow()
        val floor = floorOf(pocketed)
        val whole = checkedProperties(pocketed).volume
        val deeper = checkedProperties(Shells.moveFace(pocketed, floor, -(FLOOR - 0.1)).orThrow()).volume
        assertTrue(deeper < whole - POCKET * (POCKET - 1.0) * (FLOOR - 0.1), "the pocket deepened to near the bottom: $deeper of $whole")
        val through = Shells.moveFace(pocketed, floor, -(FLOOR + 2.0))
        assertTrue(through is Outcome.Done, "the floor pushed through the bottom: $through")
        // The pocket's width across the lean grows by one for the height from its floor to the top, from the bottom up.
        val lean = HIGH - FLOOR
        val opened = POCKET * (POCKET * HIGH + (lean * lean - FLOOR * FLOOR) / (2 * lean))
        assertNear(WIDE * WIDE * HIGH - opened, checkedProperties(through.value).volume, 1e-9, "the plate with the pocket open:")
        val down = Shells.moveRange(pocketed, floor).start
        assertTrue(down <= -(FLOOR + 2.0), "the floor goes on down through the bottom: $down")
    }
}
