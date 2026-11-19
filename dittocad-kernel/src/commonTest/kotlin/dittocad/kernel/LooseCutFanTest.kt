package dittocad.kernel

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A face cut by a curve leaving its side at a shallow angle, from a vertex the cut's curve starts a little off, outside
 * the face, parts in two. The ways out of a vertex are told apart by points a short way along each: taken from the
 * vertex, the cut's pointed out of the face, past the side, and the face's boundary did not close (a plane across the
 * M6 cowling's threaded hole where the collet body sits in it, the cut leaving the thread's edge at three degrees from
 * a vertex 1.3 microns off it). Taken from where each curve leaves, each points its own way.
 */
class LooseCutFanTest {
    @Test
    fun aFaceCutAtAShallowAngleFromALooseVertexPartsInTwo() {
        val start = Vertex(Vec3.ZERO)
        val right = Vertex(Vec3(WIDTH, 0.0, 0.0))
        val top = Vertex(Vec3(WIDTH, HEIGHT, 0.0))
        val left = Vertex(Vec3(0.0, HEIGHT, 0.0))
        val foot = Vertex(Vec3(FOOT, 0.0, 0.0))
        val direction = Vec3(cos(ANGLE), sin(ANGLE), 0.0)
        // The cut's curve starts OFF below its vertex, outside the face, and climbs to the top side.
        val from = Vec3(FOOT, -OFF, 0.0)
        val length = (HEIGHT + OFF) / sin(ANGLE)
        val above = Vertex(from + direction * length)
        val line = { a: Vertex, b: Vertex ->
            Edge(Line(a.position, (b.position - a.position).normalized()), 0.0, a.position.distanceTo(b.position), a, b)
        }
        val around = listOf(line(start, foot), line(foot, right), line(right, top), line(top, above), line(above, left), line(left, start))
            .map { Coedge(it, true) }
        val cut = Edge(Line(from, direction), 0.0, length, foot, above)
        val regions = RegionTracer(Plane(Frame.WORLD), true, Tolerance.DEFAULT).trace(around, listOf(cut))
        assertEquals(listOf(1, 1), regions.map { it.size }, "two faces of one loop each")
        assertEquals(listOf(4, 4), regions.map { it.single().coedges.size }.sorted(), "each four-sided")
    }

    private companion object {
        const val WIDTH = 6.0
        const val HEIGHT = 0.2
        const val FOOT = 0.1
        const val OFF = 0.0013
        const val ANGLE = 0.05
    }
}
