package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.construct.SupportOutlines
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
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
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ContinuedSplineTest {
    private val seam = Edge(Line(Vec3.ZERO, Vec3.X), 3.0, 4.0, Vertex(Vec3.X * 3.0), Vertex(Vec3.X * 4.0))
    private val patch = cylinder(2.0, 2.0, Frame.fromZ(-Vec3.Y, Vec3.Y), "tube").faces.single { it.surface is Cylinder }

    // Opposite parabolas meet along a generator. Each continues straight across its tangent there.
    private fun wall(side: Double, grown: Boolean): Face {
        val x0 = if (grown) -4.0 else 3.0
        val x1 = if (grown) 5.0 else 4.0
        val y0 = if (grown) -1.0 else minOf(0.0, side / 2)
        val y1 = if (grown) 1.0 else maxOf(0.0, side / 2)
        val knots = listOf(0.0, 0.0, 0.0) + (if (grown) listOf(0.5, 0.5) else emptyList()) + listOf(1.0, 1.0, 1.0)
        fun height(y: Double) = if (side * y > 0) side * y * y else 0.0
        fun row(y: Double, z: Double) = listOf(Vec3(x0, y, z), Vec3(x1, y, z))
        val inside = if (grown) listOf(row(-0.5, 0.0), row(0.0, 0.0), row(0.5, 0.0)) else listOf(row((y0 + y1) / 2, 0.0))
        val net = listOf(row(y0, height(y0))) + inside + listOf(row(y1, height(y1)))
        val surface = BSplineSurface(2, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        fun rim(y: Double): Edge {
            if (y == 0.0) return seam
            val start = Vec3(0.0, y, height(y))
            return Edge(Line(start, Vec3.X), x0, x1, Vertex(start + Vec3.X * x0), Vertex(start + Vec3.X * x1))
        }
        val low = rim(y0)
        val high = rim(y1)
        fun along(i: Int, from: Vertex, to: Vertex) = Edge(BSplineCurve(2, knots, net.map { it[i] }), 0.0, 1.0, from, to)
        val left = along(0, low.startVertex, high.startVertex)
        val right = along(1, low.endVertex, high.endVertex)
        val loop = Loop(listOf(Coedge(left, true), Coedge(high, true), Coedge(right, false), Coedge(low, false)))
        return Face(surface, true, listOf(loop), FaceName("wall.$side.$grown"))
    }

    @Test
    fun bothCrossingsLieBeyondTheOriginalSplineDomain() {
        val sides = listOf(-1.0, 1.0)
        val sheets = sides.associate { wall(it, false) to wall(it, true) }
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "box$it").faces }
            val body = Body(sheets.keys.toList() + boxes)
            val walls = body.facesOn(seam)
            val before = BooleanWork.loops
            checkWalls(walls, sheets)
            checkWalls(walls.asReversed(), sheets)
            BooleanWork.loops - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    private fun checkWalls(walls: List<Face>, sheets: Map<Face, Face>) {
        val result = SupportOutlines.of(patch, walls, sheets, Tolerance.DEFAULT).orThrow()
        val edges = walls.map { wall ->
            val regions = result.regions.getValue(wall)
            assertEquals(5, regions.size)
            assertEquals(1, regions.count { it.inWall })
            assertTrue(regions.all { it.face.name == wall.name })
            regions.filterNot { it.inWall }.forEach { assertSame(sheets.getValue(wall).surface, it.face.surface) }
            regions.flatMap { it.face.edges }.toSet()
        }
        val shared = edges.first().intersect(edges.last())
        assertEquals(3, shared.size)
        val stops = shared.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().map { it.position }.sortedBy { it.x }
        assertEquals(4, stops.size)
        stops.zip(listOf(-2.0, 2.0, 3.0, 4.0)).forEach { (at, x) -> assertNear(Vec3.X * x, at) }
    }
}
