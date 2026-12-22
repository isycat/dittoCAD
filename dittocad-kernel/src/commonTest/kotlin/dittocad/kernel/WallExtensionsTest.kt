package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.construct.SupportOutlines
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WallExtensionsTest {
    private val axis = (Vec3.X + Vec3.Y).normalized()
    private val cut = cylinder(3.0, 20.0, Frame.fromZ(axis * -10.0, axis), "tube").faces.single { it.surface is Cylinder }

    @Test
    fun twoCrossingsBeyondOneEndUseAdjacentIntervals() {
        for (height in listOf(4.0, -6.0)) {
            val stock = box(2.0, 2.0, 2.0, Vec3.Z * height, "wall")
            val pair = stock.faces.filter { (it.normalAt(Vec3.ZERO) dot axis) < 0.0 }
            val seam = pair.first().edges.single { it in pair.last().edges }
            val counts = listOf(10, 1000).map { count ->
                val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
                trace(Body(stock.faces + boxes), seam)
            }
            assertEquals(counts.first(), counts.last())
        }
    }

    private fun trace(body: Body, seam: Edge): Long {
        val before = BooleanWork.loops
        val walls = body.facesOn(seam)
        val extended = walls.associateWith { face ->
            val normal = face.normalAt(Vec3.ZERO)
            val at = if ((normal dot Vec3.X) < 0.0) Vec3(0.0, -8.0, -8.0) else Vec3(-8.0, 0.0, -8.0)
            box(16.0, 16.0, 16.0, at, "continued").faces.single { it.normalAt(at) == normal }
        }
        val result = SupportOutlines.of(cut, walls, extended, Tolerance.DEFAULT).orThrow()
        val edges = walls.map { wall ->
            val regions = result.regions.getValue(wall)
            assertEquals(4, regions.size)
            assertNear(256.0, regions.sumOf { it.area })
            assertNear(4.0, regions.filter { it.inWall }.sumOf { it.area })
            regions.flatMap { it.face.edges }.toSet()
        }
        val common = edges.first().intersect(edges.last())
        assertEquals(3, common.size)
        val lengths = common.map { it.startVertex.position.distanceTo(it.endVertex.position) }.sorted()
        lengths.zip(listOf(1.0, 2.0, 6.0)).forEach { (actual, expected) -> assertNear(expected, actual) }
        val traced = BooleanWork.loops - before
        assertTrue(traced > 0)
        return traced
    }
}
