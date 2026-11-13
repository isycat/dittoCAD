package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Heals
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Delete on faces of any solid: the faces go and the faces round them close the gap. */
class HealsTest {
    private val plate = box(60.0, 40.0, 10.0, name = "plate")
    private val plateFaces = plate.faces.map { it.name }.toSet()

    @Test
    fun aHolesWallDeletedFillsTheHole() {
        val drilled = Booleans.subtract(plate, cylinder(6.0, 30.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, -10.0)), "hole")).orThrow()
        val filled = Heals.deleteFaces(drilled, setOf(FaceName("hole.side0"))).orThrow()
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(filled).volume, 1e-9, "the plate whole")
        assertEquals(plateFaces, filled.faces.map { it.name }.toSet())
    }

    @Test
    fun aBlindHolesWallAndFloorDeletedFillIt() {
        val drilled = Booleans.subtract(plate, cylinder(6.0, 20.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, 4.0)), "hole")).orThrow()
        val hole = drilled.faces.filter { it.name.value.startsWith("hole") }.map { it.name }.toSet()
        assertEquals(2, hole.size, "its wall and its floor")
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(Heals.deleteFaces(drilled, hole).orThrow()).volume, 1e-9)
    }

    @Test
    fun aBossesFacesDeletedLeaveThePlate() {
        val bossed = Booleans.union(plate, cylinder(5.0, 8.0, Frame.WORLD.copy(origin = Vec3(30.0, 20.0, 10.0)), "boss")).orThrow()
        val boss = bossed.faces.filter { it.name.value.startsWith("boss") }.map { it.name }.toSet()
        val healed = Heals.deleteFaces(bossed, boss).orThrow()
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(healed).volume, 1e-9)
        assertEquals(plateFaces, healed.faces.map { it.name }.toSet())
    }

    @Test
    fun aFilletDeletedLeavesTheSharpEdge() {
        val front = plate.faces.first { it.surface is Plane && it.bounds.max.y < 1e-9 }.name
        val rounded = Blends.fillet(plate, Blends.edgesBetween(plate, front, FaceName("plate.top")), 4.0, "edge").orThrow()
        val round = rounded.faces.single { it.name.value.startsWith("edge") }.name
        assertNear(60.0 * 40.0 * 10.0, checkedProperties(Heals.deleteFaces(rounded, setOf(round)).orThrow()).volume, 1e-9)
    }

    /** A face whose neighbours cannot close over it is refused, saying so, the solid left as it was. */
    @Test
    fun aFaceNothingCanCloseOverIsRefused() {
        val failed = Heals.deleteFaces(plate, setOf(FaceName("plate.top")))
        assertTrue(failed is Outcome.Failed, "a block's top: its sides never meet above it")
    }
}
