package dittocad.kernel.blend

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Vertex
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SteppedArcTest {
    private val fit = Tolerance(linear = 0.0001)
    private val ring = Torus(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 6.0, 2.0)
    private val bore = Cylinder(Frame(Vec3(0.0, 0.0, -1.25), Vec3.Z, Vec3.X), 1.0)

    private fun at(z: Double, side: Double = 1.0): Vec3 {
        val dz = z - bore.frame.origin.z
        val x = side * sqrt(bore.radius * bore.radius - dz * dz)
        val outer = ring.major + sqrt(ring.minor * ring.minor - z * z)
        return Vec3(x, -sqrt(outer * outer - x * x), z)
    }

    private fun Curve.atPoint(p: Vec3): Vec3 = point(parameter(p)).also { assertTrue(it.distanceTo(p) <= fit.linear) }

    @Test
    fun aStepAcrossTheCylindersWidestPointFollowsTheArc() {
        val a = at(-1.4)
        val b = at(-1.1)
        val mid = at(bore.frame.origin.z)
        val region = Aabb(a, a).including(b).grown(a.distanceTo(b))
        val found = assertIs<SurfaceIntersection.Curves>(intersect(ring, bore, fit, region))
        val expected = found.curves.single().atPoint(mid)
        assertTrue(expected.x > maxOf(a.x, b.x))
        listOf(10, 1000).forEach { count ->
            forgetLately()
            val boxes = BoxTree(
                (0..count).map { index ->
                    val by = Vec3.X * (index * 10.0)
                    Aabb(region.min + by, region.max + by)
                },
            )
            val cells = TracingWork.cells
            val walks = TracingWork.followedThrough
            val got = boxes.overlapping(region, fit.linear).map {
                assertNotNull(meetingCurve(ring, bore, Vertex(a), Vertex(b), fit))
            }.single()
            got.atPoint(a)
            got.atPoint(b)
            assertTrue(expected.distanceTo(got.atPoint(mid)) <= fit.linear)
            assertEquals(1L, TracingWork.followedThrough - walks)
            assertEquals(cells, TracingWork.cells)
            forgetLately()
        }
    }

    @Test
    fun aTurnBackInHeightNeedsTheWholeSearch() {
        forgetLately()
        val a = at(-0.26)
        val b = at(-0.26, -1.0)
        val cells = TracingWork.cells
        val got = assertNotNull(meetingCurve(bore, ring, Vertex(a), Vertex(b), fit))
        got.atPoint(a)
        got.atPoint(b)
        got.atPoint(at(bore.frame.origin.z + bore.radius))
        assertTrue(TracingWork.cells > cells)
        forgetLately()
    }
}
