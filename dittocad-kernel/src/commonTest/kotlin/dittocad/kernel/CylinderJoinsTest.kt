package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.FaceSlabs
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CylinderJoinsTest {
    private val fit = Tolerance.DEFAULT
    private val walls = FaceSlabs(0.5, fit)
    private val tab = box(6.0, 6.0, 5.0, Vec3(0.0, -3.0, 0.0))
    private val part = Booleans.union(cylinder(5.0, 5.0), tab).orThrow()
    private val tubes = part.faces.filter { it.surface is Cylinder }

    @Test
    fun eachInsideCornerReachesTheIntersectionOfBothOffsetWalls() {
        val counts = listOf(10, 1000).map { size ->
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val stock = Body(part.faces + others)
            var seen = 0
            val joins = tubes.flatMap { wall ->
                walls.cylinderJoins(wall) { edge ->
                    seen++
                    stock.facesOn(edge).singleOrNull { it !== wall }
                }
            }
            assertEquals(2, joins.size)
            for (sign in listOf(-1.0, 1.0)) {
                val gap = Vec3(3.85, sign * 2.7, 2.5)
                val hollow = Vec3(3.7, sign * 2.45, 2.5)
                assertEquals(1, joins.count { it.locate(gap, fit) == Containment.INSIDE })
                assertTrue(joins.all { it.locate(hollow, fit) == Containment.OUTSIDE })
            }
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
