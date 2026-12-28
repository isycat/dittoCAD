package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.PipeSectionWork
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.RegionTraces
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.normalSections
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PipeSectionTest {
    private val flat = Plane(Frame.WORLD)
    private val fit = Tolerance.DEFAULT

    private fun section(pipe: Pipe, at: Double, reverse: Boolean = false): Circle {
        val point = pipe.spine.point(at)
        val axis = pipe.spine.derivative(at).normalized()
        val plane = Plane(Frame.fromZ(point, if (reverse) -axis else axis))
        val half = Vec3(1.1, 1.1, 1.1) * pipe.radius
        val middle = point + Vec3.Z * (pipe.radius / 2)
        val box = Aabb(middle - half, middle + half)
        val regions = RegionTraces.covered
        val steps = TracingWork.walkSteps
        val result = if (reverse) intersect(pipe, plane, fit, box) else intersect(plane, pipe, fit, box)
        val ring = assertIs<Circle>(assertIs<SurfaceIntersection.Curves>(result).curves.single())
        assertEquals(regions, RegionTraces.covered)
        assertEquals(steps, TracingWork.walkSteps)
        assertTrue(ring.frame.origin.distanceTo(point) <= fit.linear)
        assertEquals(pipe.radius, ring.radius)
        for (angle in listOf(0.0, PI / 2, PI, -PI / 2)) {
            val p = ring.point(angle)
            assertTrue(abs(plane.signedDistance(p)) <= fit.linear)
            assertTrue(abs(pipe.signedDistance(p)) <= fit.linear)
        }
        return ring
    }

    @Test
    fun onlyTheRingsWithinReachAreKept() {
        val ellipse = Pipe(Ellipse(Frame.WORLD, 10.0, 7.0), 0.2, flat, 0.0)
        section(ellipse, 0.0)
        section(ellipse, PI / 2, reverse = true)
        section(Pipe(Circle(Frame.WORLD, 10.0), 0.2, flat, 0.0), 0.6)
        section(Pipe(Line(Vec3.ZERO, Vec3.X), 0.2, flat, 0.0), 4.0)
        val both = intersect(ellipse, Plane(Frame.fromZ(Vec3.ZERO, Vec3.Y)), fit)
        val circles = assertIs<SurfaceIntersection.Curves>(both).curves.map { assertIs<Circle>(it) }
        assertEquals(listOf(-10.0, 10.0), circles.map { it.frame.origin.x }.sorted())
    }

    @Test
    fun bothEndsAndTheMiddleOfACurvedFilletNeedNoWalk() {
        val wide = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Z), 20.0)
        val upright = Cylinder(Frame.WORLD, 8.0)
        val region = Aabb(Vec3(-4.0, -20.0, 16.0), Vec3(4.0, 20.0, 24.0))
        val crossing = assertIs<SurfaceIntersection.Curves>(intersect(wide, upright, fit, region))
        val spine = assertIs<IntersectionCurve>(crossing.curves.first()).between(0.0, 10.0)
        val pipe = Pipe(spine, 1.0, wide, 0.0)
        section(pipe, 0.0)
        section(pipe, spine.knots.last() / 2, reverse = true)
        section(pipe, spine.knots.last())
    }

    private fun arc(count: Int): IntersectionCurve {
        val angles = (-count / 2..count / 2).map { it * 0.004 }
        val circle = Circle(Frame.WORLD, 10.0)
        val trace = Trace(
            angles.map(circle::point),
            angles.map { circle.derivative(it).normalized() },
            false,
            List(count) { 1.0 / circle.radius },
        )
        return IntersectionCurve(Sphere(Frame.WORLD, circle.radius), flat, trace)
    }

    @Test
    fun onlyTheTwoPiecesAtTheCutAreRead() {
        for (count in listOf(10, 1000)) {
            val spine = arc(count)
            val pipe = Pipe(spine, 0.01, flat, 0.0)
            val before = PipeSectionWork.pieces
            val circle = section(pipe, spine.knots[count / 2])
            assertEquals(2L, PipeSectionWork.pieces - before)
            assertTrue(circle.frame.origin.distanceTo(Vec3.X * 10.0) <= fit.linear)
        }
    }

    @Test
    fun aPlaneThatCanCutThePipeAgainStillNeedsTheTracer() {
        val spine = arc(1000)
        val pipe = Pipe(spine, 0.2, flat, 0.0)
        val point = Vec3.X * 10.0
        val normal = Plane(Frame.fromZ(point, Vec3.Y))
        val wide = Aabb(Vec3(-15.0, -15.0, -1.0), Vec3(15.0, 15.0, 1.0))
        assertNull(pipe.normalSections(normal, fit, wide))
        val tilted = Plane(Frame.fromZ(point, (Vec3.Y + Vec3.Z).normalized()))
        val half = Vec3(0.5, 0.5, 0.5)
        val local = Aabb(point - half, point + half)
        assertNull(pipe.normalSections(tilted, fit, local))
        val found = assertIs<SurfaceIntersection.Curves>(intersect(tilted, pipe, fit, local))
        assertIs<IntersectionCurve>(found.curves.single())
    }
}
