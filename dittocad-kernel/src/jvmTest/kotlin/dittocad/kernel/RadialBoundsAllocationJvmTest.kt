package dittocad.kernel

import dittocad.kernel.boolean.supportsApart
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertTrue

@Alone
class RadialBoundsAllocationJvmTest {
    private fun faceOn(surface: Surface, min: Vec3, max: Vec3): Face {
        val v0 = Vertex(Vec3(min.x, min.y, min.z))
        val v1 = Vertex(Vec3(max.x, min.y, min.z))
        val v2 = Vertex(Vec3(max.x, max.y, max.z))
        val v3 = Vertex(Vec3(min.x, max.y, max.z))
        fun seg(a: Vertex, b: Vertex) =
            Coedge(Edge(Line(a.position, (b.position - a.position).normalized()), 0.0, a.position.distanceTo(b.position), a, b), true)
        return Face(surface, true, listOf(Loop(listOf(seg(v0, v1), seg(v1, v2), seg(v2, v3), seg(v3, v0)))), FaceName("f"))
    }

    @Test
    fun supportsApartAllocatesZeroBytesPerCheck() {
        val tilted = Frame.fromZ(Vec3.ZERO, Vec3(1.0, 1.0, 1.0).normalized())
        val planeFace = faceOn(Plane(tilted), Vec3(-5.0, -5.0, -5.0), Vec3(5.0, 5.0, 5.0))
        val cylFace = faceOn(Cylinder(Frame.WORLD, 5.0), Vec3(-6.0, -6.0, 0.0), Vec3(6.0, 6.0, 10.0))
        val coneFace = faceOn(Cone(Frame.WORLD, 5.0, 0.5), Vec3(-10.0, -10.0, 0.0), Vec3(10.0, 10.0, 10.0))
        val torusFace = faceOn(Torus(Frame.WORLD, 10.0, 2.0), Vec3(-13.0, -13.0, -3.0), Vec3(13.0, 13.0, 3.0))
        val boxFace = Solids.box(Vec3(2.0, 2.0, 2.0), "b", Frame(Vec3(-1.0, -1.0, 1.0), Vec3.X, Vec3.Y), Tolerance.DEFAULT).orFail()
            .faces.first()
        val start = Vec3(-2.0, -2.0, 6.0)
        val end = Vec3(6.0, 6.0, 6.0)
        val line = Edge(Line(start, (end - start).normalized()), 0.0, start.distanceTo(end), Vertex(start), Vertex(end))
        val circleV = Vertex(Vec3(5.0, 0.0, 2.0))
        val circle = Edge(Circle(Frame(Vec3(0.0, 0.0, 2.0), Vec3.X, Vec3.Y), 5.0), 0.0, 2 * PI, circleV, circleV)

        // Pre-warm lazy face.extent and edge.bounds before measuring supportsApart itself.
        listOf(planeFace, cylFace, coneFace, torusFace, boxFace).forEach { it.extent }
        line.bounds
        circle.bounds

        var sink = 0
        fun batch(): Int {
            var count = 0
            repeat(CALLS) {
                if (supportsApart(planeFace, boxFace, REACH)) count++
                if (supportsApart(cylFace, boxFace, REACH)) count++
                if (supportsApart(coneFace, boxFace, REACH)) count++
                if (supportsApart(torusFace, boxFace, REACH)) count++
                if (supportsApart(line, boxFace, REACH)) count++
                if (supportsApart(circle, boxFace, REACH)) count++
            }
            return count
        }

        repeat(WARMUP) { sink += batch() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(id)
        sink += batch()
        val after = bean.getThreadAllocatedBytes(id)
        val perCall = (after - before) / (CALLS * 6L)
        assertTrue(sink > 0)
        assertTrue(perCall == 0L, "Expected 0 B/call in supportsApart, measured $perCall B/call")
    }

    private companion object {
        const val REACH = 1e-4
        const val WARMUP = 20
        const val CALLS = 1_000
    }
}
