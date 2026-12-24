package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.construct.PlaneCorners
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.edgesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull

class PlaneCornersTest {
    private val precision = Tolerance.DEFAULT
    private val wall = 0.5
    private val blank = box(8.0, 8.0, 8.0)
    private val pocket = box(4.0, 4.0, 5.0, Vec3(2.0, 2.0, 4.0), "pocket")
    private val stock = Booleans.subtract(blank, pocket, precision).orThrow()

    @Test
    fun everyPointOfTheCavityClearsTheFloorAndSidesOfTheSocket() {
        val result = Shells.shell(stock, wall, emptySet(), "shell").orThrow()
        val cavity = result.shells.single { shell -> shell.all { it.bounds.minZ > precision.linear } }
        // For axis-aligned walls a gap between the boxes bounds the distance over the entire pair of faces.
        cavity.forEach { inner ->
            stock.faces.forEach { outer ->
                assertFalse(inner.bounds.overlaps(outer.bounds, wall - precision.linear), "${inner.name} reaches ${outer.name}")
            }
        }
        val removed = 7.0 * 7.0 * 7.0 - 5.0 * 5.0 * 4.0
        assertNear(removed, stock.properties.volume - checkedProperties(result).volume)
    }

    @Test
    fun theFourSidesAndFourFloorEdgesReadOnlyTheirNeighbours() {
        val corners = PlaneCorners(wall, precision, stock)
        val slabs = FaceSlabs(wall, precision)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(stock.faces + others)
            var seen = 0
            val joins = corners.joins(stock.faces, emptySet(), slabs) { edge ->
                group.edgesMeeting(edge.bounds, precision.linear).also { seen += it.size }
            }
            assertEquals(8, assertNotNull(joins).size)
            seen
        }
        assertEquals(counts.first(), counts.last())
    }
}
