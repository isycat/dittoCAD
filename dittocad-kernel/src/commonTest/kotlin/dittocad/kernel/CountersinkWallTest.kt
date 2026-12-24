package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CountersinkWall
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CountersinkWallTest {
    private val t = 0.5
    private val fit = Tolerance.DEFAULT
    private val part = cut()
    private val cone = part.faces.single { it.surface is Cone }

    private fun cut(): Body {
        val stock = box(20.0, 5.0, 3.0, Vec3(-10.0, 6.5, 0.0))
        val section = listOf(Vec2(0.0, 2.0), Vec2(6.75, 2.0), Vec2(8.75, 4.0), Vec2(0.0, 4.0))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val cutter = Solids.revolve(Profile.polygon(section), side, axis, 2 * PI, "cut").orThrow()
        return Booleans.subtract(stock, cutter).orThrow()
    }

    @Test
    fun onlyTheAreaAboveTheOffsetSideOpens() {
        val shell = assertNotNull(DeMorganShell.hollow(part, t, setOf(cone.name), "shell", fit))
        val side = Vec3(0.0, 6.99, 2.2)
        val opening = Vec3(0.0, 7.2, 2.4)
        assertEquals(Containment.INSIDE, part.locate(opening, fit))
        assertEquals(Containment.OUTSIDE, shell.locate(opening, fit))
        assertEquals(Containment.INSIDE, shell.locate(side, fit))
        assertEquals(Containment.BOUNDARY, shell.locate(Vec3(0.0, 7.0, 2.2), fit))
    }

    @Test
    fun theSideContinuesAcrossTheNotchOnlyIfItCoversTheFloorAndLeavesAnOpening() {
        assertNull(CountersinkWall(0.2, fit, part::facesOn).wall(cone))
        assertNull(CountersinkWall(0.7, fit, part::facesOn).wall(cone))
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val rim = CountersinkWall(t, fit) { edge ->
                seen++
                group.facesOn(edge)
            }
            val wall = assertNotNull(rim.wall(cone))
            val tool = Prisms.of(wall.extended, -t, "side", fit).orThrow()
            assertNear(20.0 * 3.0 * t, checkedProperties(tool).volume)
            seen
        }
        assertEquals(listOf(7, 7), counts)
    }
}
