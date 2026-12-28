package dittocad.kernel

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.nextUp
import kotlin.math.ulp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LastCellTest {
    private val x = 1073741824.0
    private val next = x.nextUp()

    private fun region(steps: Int): Aabb {
        val end = x + steps * x.ulp
        return Aabb(Vec3(x, x, x), Vec3(end, end, end))
    }

    private fun contact(height: Double, count: Int): List<Long> {
        val at = Vec3(x, x, height)
        val block = box(2.0, 2.0, 1.0, at - Vec3(1.0, 1.0, 1.0))
        val top = block.faces.single { face -> face.edges.all { it.midpoint.z == height } }
        val distant = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (2.0 * it), "far$it").faces }
        val body = Body(block.faces + distant)
        val floor = assertIs<Plane>(body.facesCalled(top.name).single().surface)
        val radius = 2 * x.ulp
        val ball = Sphere(Frame(at + Vec3.Z * radius, Vec3.X, Vec3.Y), radius)
        val counts = listOf(1, 2, 4, 8).map { steps ->
            val start = TracingWork.cells
            val found = tracedBranches(floor, ball, region(steps))
            assertEquals(listOf(at), found.crossings)
            assertTrue(found.curves.isEmpty())
            TracingWork.cells - start
        }
        assertEquals(1L, counts.first())
        return counts
    }

    @Test
    fun bothEndsOfTheLastCellKeepTheirContact() {
        for (height in listOf(x, next)) {
            assertEquals(contact(height, 10), contact(height, 1000))
        }
    }
}
