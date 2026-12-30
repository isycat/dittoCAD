package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.ScanWork
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.crossings
import dittocad.kernel.topology.holds
import kotlin.test.Test
import kotlin.test.assertEquals

class ScanParityTest {
    private val plane = Plane(Frame.WORLD)

    private fun ring(x: Double, radius: Double, forward: Boolean): Loop {
        val circle = Circle(Frame.WORLD.copy(origin = Vec3.X * x), radius)
        val vertex = Vertex(circle.point(0.0))
        val edge = Edge(circle, 0.0, TWO_PI, vertex, vertex)
        return Loop(listOf(Coedge(edge, forward)))
    }

    private fun solves(holes: Int): Long {
        val outer = ring(0.0, 3.0 * holes, true)
        val inner = List(holes) { ring(3.0 * it, 1.0, false) }
        val face = Face(plane, true, listOf(outer) + inner, FaceName("plate"))
        return listOf(-1.5, 0.0, 1.5, 3.0).sumOf { x ->
            val point = Vec3(x, 0.25, 0.0)
            val scan = plane.scan(point.y)
            val crossings = face.edges.sumOf { edge -> edge.crossings(scan).count { it > x } }
            val before = ScanWork.edges
            assertEquals(crossings % 2 == 1, face.holds(point, Tolerance.DEFAULT))
            ScanWork.edges - before
        }
    }

    @Test
    fun holesEntirelyBeyondThePointNeedNoRoots() {
        assertEquals(6L, solves(10))
        assertEquals(6L, solves(1_000))
    }
}
