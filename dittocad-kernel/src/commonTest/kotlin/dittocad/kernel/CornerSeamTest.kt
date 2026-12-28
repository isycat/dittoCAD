package dittocad.kernel

import dittocad.kernel.construct.CornerSeam
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CornerSeamTest {
    private val piece = box(2.0, 2.0, 2.0)
    private val height = Vec3.Z * 2.0
    private val ends = listOf(Vec3.Y, Vec3.X, Vec3.X + height, Vec3.Y + height)
    private val seam = CornerSeam(
        piece.faces.single { it.bounds.max.z == 0.0 },
        piece.faces.single { it.bounds.max.x == 0.0 },
        piece.faces.single { it.bounds.max.y == 0.0 },
        piece.faces.single { it.bounds.min.z == height.z },
    )

    private fun bevel(vertices: List<Vertex>): CornerSeam.Cover {
        val edges = (vertices + vertices.first()).zipWithNext { a, b ->
            val by = b.position - a.position
            Edge(Line(a.position, by.normalized()), 0.0, by.length, a, b)
        }
        val plane = Plane(Frame(Vec3.Y, (Vec3.X - Vec3.Y).normalized(), Vec3.Z))
        val cut = Face(plane, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("cut"))
        return CornerSeam.Cover(edges.map { listOf(it) }, listOf(cut))
    }

    @Test
    fun aTrimThatMissesTheEndCannotCutTheCorner() {
        val misplaced = ends.map { it + Vec3.X }
        assertNull(seam.cut(piece, misplaced, Tolerance.DEFAULT, ::bevel))
    }

    @Test
    fun onlyTheFourFacesSharingTheSeamAndItsEndsChange() {
        val cut = assertNotNull(seam.cut(piece, ends, Tolerance.DEFAULT, ::bevel))
        assertNear(7.0, checkedProperties(cut).volume)
        for (size in listOf(10, 1000)) {
            val far = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (3.0 * it), "far$it").faces }
            val stock = Body(piece.faces + far)
            val made = assertNotNull(seam.cut(stock, ends, Tolerance.DEFAULT, ::bevel))
            assertTrue(far.all { made.faceCalled(it.name) === it })
            assertEquals(4, stock.faces.count { made.faceCalled(it.name) !== it })
            assertEquals(1, made.faces.size - stock.faces.size)
        }
    }
}
