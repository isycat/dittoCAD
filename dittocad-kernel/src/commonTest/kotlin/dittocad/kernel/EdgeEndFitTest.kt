package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.withEdges
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EdgeEndFitTest {
    private val stock = box(2.0, 2.0, 2.0)
    private val edge = stock.edges.first { it.startVertex.position.z != it.endVertex.position.z }

    private fun input(start: Double, end: Double): Body = Body(
        stock.faces.map { face ->
            val plane = face.surface as Plane
            val frame = plane.frame
            if (frame.z.z == 0.0) return@map face
            val offset = if (frame.origin.z == edge.startVertex.position.z) start else end
            val placed = Frame(frame.origin + Vec3.Z * offset, frame.x, frame.y)
            Face(Plane(placed), face.forward, face.loops, face.name)
        },
    )

    private fun checkEnds(start: Double, end: Double, extra: Int = 0): List<Vec3?> {
        val short = Edge(edge.curve, edge.start + start, edge.end - end, edge.startVertex, edge.endVertex)
        val changed = mapOf(edge to (short to false))
        val result = Body(stock.faces.map { it.withEdges(changed) })
        val others = List(extra) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
        val file = Body(input(0.0001, 0.0007).faces + others.flatMap { it.faces })
        return BodyCheck.newFindings(result, listOf(file), Tolerance.DEFAULT).map { it.at }
    }

    @Test
    fun onlyTheEdgesAtTheCornerAreCompared() {
        fun checks(extra: Int): Long {
            val before = CheckWork.excused
            assertTrue(checkEnds(0.0001, 0.0007, extra).isEmpty())
            return CheckWork.excused - before
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }

    @Test
    fun eachCornerInheritsOnlyItsOwnFit() {
        assertTrue(checkEnds(0.0001, 0.0007).isEmpty())
        assertEquals(listOf(edge.startVertex.position), checkEnds(0.0005, 0.0007))
        assertEquals(listOf(edge.endVertex.position), checkEnds(0.0001, 0.003))
        assertEquals(listOf(edge.startVertex.position, edge.endVertex.position), checkEnds(0.0005, 0.003))
    }
}
