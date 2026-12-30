package dittocad.kernel

import dittocad.kernel.check.MeasureWork
import dittocad.kernel.check.area
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoundMeasureTest {
    private val radius = 1.5
    private val height = 4.0
    private val name = FaceName("wall")

    private fun wall(at: Vec3): Face {
        fun ring(z: Double, forward: Boolean): Loop {
            val circle = Circle(Frame(at + Vec3.Z * z, Vec3.X, Vec3.Y), radius)
            val pin = Vertex(circle.point(0.0))
            val edge = Edge(circle, 0.0, 2 * PI, pin, pin)
            return Loop(listOf(Coedge(edge, forward)))
        }
        val cylinder = Cylinder(Frame(at, Vec3.X, Vec3.Y), radius)
        return Face(cylinder, true, listOf(ring(0.0, true), ring(height, false)), name)
    }

    @Test
    fun onlyTheFarRingNeedsPointsAcrossTheCylinder() {
        fun points(count: Int): Long {
            val others = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(listOf(wall(Vec3.Y * count.toDouble())) + others)
            val face = checkNotNull(model.faceCalled(name))
            val before = MeasureWork.points
            val tangents = MeasureWork.closureTangents
            val area = face.area()
            val around = MeasureWork.points - before
            val start = MeasureWork.points
            val measured = face.measure
            val total = MeasureWork.points - start
            assertTrue(around > 0L)
            assertEquals(2 * PI * radius * height, area, Tolerance.DEFAULT.linear)
            assertEquals(area, -measured.area, Tolerance.DEFAULT.linear)
            assertEquals(area * radius / 3.0, -measured.volume, Tolerance.DEFAULT.linear)
            assertEquals(tangents, MeasureWork.closureTangents)
            // Both rings are summed along. Only the far one needs the strip's midpoint per node.
            assertEquals(3 * around, 2 * total)
            return total
        }
        assertEquals(points(10), points(1_000))
    }
}
