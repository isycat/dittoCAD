package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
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
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun doubleDip(rise: Double, dip: Double): Body {
    val profile = listOf(
        -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0,
        1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0,
    )
    val offsets = listOf(rise, -rise - 2 * dip, rise, -rise - 2 * dip, rise)
    val centres = offsets.mapIndexed { i, dx -> Vec3(5.0 + dx, 0.0, 2.0 * i) }
    val net = profile.map { (x, y) -> centres.map { it + Vec3(x, y, 0.0) } }
    val weights = profile.indices.map { i -> List(centres.size) { if (i % 2 == 0) 1.0 else sqrt(0.5) } }
    val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0)
    val v = listOf(0.0, 0.0, 0.0, 4.0, 4.0, 8.0, 8.0, 8.0)
    val surface = BSplineSurface(2, 2, u, v, net, weights)
    fun rim(c: Vec3): Edge {
        val pt = Vertex(c - Vec3.X)
        return Edge(Circle(Frame(c, -Vec3.X, -Vec3.Y), 1.0), 0.0, 2 * PI, pt, pt)
    }
    val low = rim(centres.first())
    val high = rim(centres.last())
    val line = Edge(checkNotNull(surface.seam), 0.0, 8.0, low.startVertex, high.startVertex)
    val loop = Loop(listOf(Coedge(low, true), Coedge(line, true), Coedge(high, false), Coedge(line, false)))
    val side = Face(surface, true, listOf(loop), FaceName("tube"))
    fun lid(edge: Edge, up: Boolean, name: String) =
        Face(Plane((edge.curve as Circle).frame), up, listOf(Loop(listOf(Coedge(edge, up)))), FaceName(name))
    return Body(listOf(side, lid(low, false, "start"), lid(high, true, "end")))
}

class CylinderSeamTest {
    private val bar = cylinder(4.0, 12.0, Frame(-Vec3.Z * 2.0, Vec3.X, Vec3.Y))
    private val filed = bar.faces.map { face ->
        val plane = face.surface as? Plane
        if (plane == null || plane.frame.origin.z <= 0.0) return@map face
        val frame = plane.frame
        val away = Plane(Frame(frame.origin + Vec3.Z * 0.00075, frame.x, frame.y))
        Face(away, face.forward, face.loops, face.name)
    }

    @Test
    fun aLooseCapDoesNotJoinTheTwoDips() {
        for (depth in listOf(0.002, 0.005)) {
            val tube = doubleDip(0.0002, depth)
            val exact = Booleans.intersect(tube, bar).orThrow()
            val stock = Body(filed)
            for ((a, b) in listOf(tube to stock, stock to tube)) {
                val hit = Booleans.intersect(a, b).orThrow()
                assertEquals(2, hit.shells.size)
                assertEquals(emptyList(), BodyCheck.findings(hit))
                assertEquals(MassProperties.of(exact).volume, MassProperties.of(hit).volume, Tolerance.DEFAULT.linear)
            }
        }
    }

    @Test
    fun theSeamOnlyMeetsLocalEdges() {
        fun pairs(count: Int): Long {
            val remote = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val stock = Body(filed + remote.flatMap { it.faces })
            val tube = doubleDip(0.0002, 0.002)
            val before = BooleanWork.edgePairs
            assertEquals(2, Booleans.intersect(tube, stock).orThrow().shells.size)
            return BooleanWork.edgePairs - before
        }
        val small = pairs(10)
        assertTrue(small > 0)
        assertEquals(small, pairs(1000))
    }
}
