package dittocad.kernel

import dittocad.kernel.check.area
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.EdgesWeighed
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TorusSeamTest {
    private val radius = 6.0
    private val tube = 2.0
    private val quarter = PI / 2

    private fun patch(ring: Torus): Face {
        val high = Circle(Frame(Vec3.Z * tube, Vec3.X, Vec3.Y), radius)
        val inner = Circle(Frame.WORLD, radius - tube)
        fun meridian(axis: Vec3) = Circle(Frame(axis * radius, axis, Vec3.Z), tube)
        val a = Vertex(high.point(0.0))
        val b = Vertex(high.point(quarter))
        val c = Vertex(inner.point(quarter))
        val d = Vertex(inner.point(0.0))
        val edges = listOf(
            Coedge(Edge(high, 0.0, quarter, a, b), true),
            Coedge(Edge(meridian(Vec3.Y), quarter, PI, b, c), true),
            Coedge(Edge(inner, 0.0, quarter, d, c), false),
            Coedge(Edge(meridian(Vec3.X), quarter, PI, a, d), false),
        )
        return Face(ring, true, listOf(Loop(edges)), FaceName("ring"))
    }

    @Test
    fun aTrimOnTheTubeSeamHasTheSameAreaAndInsideAsOneAwayFromIt() {
        for (seam in listOf(-PI, 0.0, quarter, quarter + quarter / 2)) {
            val ring = Torus(Frame.WORLD, radius, tube, seam)
            val face = patch(ring)
            val area = quarter * tube * (radius * quarter - tube)
            assertNear(area, face.area())
            assertEquals(Containment.INSIDE, face.locate(ring.point(Vec2(quarter / 2, PI - quarter / 2)), Tolerance.DEFAULT))
            assertEquals(Containment.OUTSIDE, face.locate(ring.point(Vec2(quarter / 2, quarter / 2)), Tolerance.DEFAULT))
        }
    }

    @Test
    fun theScanOnlyReadsThePickedTrim() {
        fun reads(count: Int): Long {
            val ring = Torus(Frame.WORLD, radius, tube)
            val face = patch(ring)
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius * (it + 1)), "other$it").faces }
            val group = Body(listOf(face) + others)
            val target = checkNotNull(group.faceNamed(face.name))
            val before = EdgesWeighed.count
            val point = ring.point(Vec2(quarter / 2, PI - quarter / 2))
            assertEquals(Containment.INSIDE, target.locate(point, Tolerance.DEFAULT))
            return EdgesWeighed.count - before
        }
        val few = reads(10)
        assertTrue(few > 0)
        assertEquals(few, reads(1000))
    }
}
