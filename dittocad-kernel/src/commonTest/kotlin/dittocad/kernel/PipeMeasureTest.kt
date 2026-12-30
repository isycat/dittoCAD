package dittocad.kernel

import dittocad.kernel.check.MeasureWork
import dittocad.kernel.check.ringIntegral
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PipeMeasureTest {
    private val major = 7.0
    private val radius = 2.0
    private val plane = Plane(Frame.WORLD)
    private val fit = Tolerance.DEFAULT.linear

    private fun rim(r: Double, forward: Boolean): Loop {
        val circle = Circle(Frame.WORLD, r)
        val start = Vertex(circle.point(0.0))
        return Loop(listOf(Coedge(Edge(circle, 0.0, 2 * PI, start, start), forward)))
    }

    private fun topHalf(): Body {
        val pipe = Pipe(Circle(Frame.WORLD, major), radius, plane, -PI)
        val ends = listOf(rim(major + radius, true), rim(major - radius, false))
        val top = Face(pipe, true, ends, FaceName("ring"))
        val bottom = Face(plane, false, ends.map { it.reversed() }, FaceName("bottom"))
        return Body(listOf(top, bottom))
    }

    @Test
    fun aHalfTorusSumsOnlyAlongItsTwoRims() {
        assertEquals(points(10), points(1000))
    }

    private fun points(count: Int): Long {
        val stock = Body(
            (1..count).flatMap {
                val frame = Frame(Vec3(12.0 * it, 0.0, 0.0), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$it", frame).orThrow().faces
            },
        )
        val half = topHalf()
        val body = carriedBody(stock, emptyMap(), half.faces)
        forgetLately()
        val points = MeasureWork.points
        val pieces = MeasureWork.pieces
        val top = checkNotNull(body.faceCalled(FaceName("ring"))).measure
        val work = MeasureWork.points - points
        assertTrue(work > 0)
        // Each rim interval uses the 15-point rule once, with no inner rule across the pipe.
        assertEquals(15L * (MeasureWork.pieces - pieces), work)
        assertEquals(2 * PI * PI * major * radius, -top.area, fit)
        assertEquals(4 * PI * major * radius, -top.facing.z, fit)
        assertEquals(4 * PI * major * radius * radius, -top.surfaceMoment.z, fit)
        assertEquals(PI * PI * major * radius * radius, half.properties.volume, fit)
        assertEquals(4 * radius / (3 * PI), half.properties.centroid.z, fit)
        return work
    }

    @Test
    fun aQuarterCircleReversedOnAnInwardPipeKeepsItsArea() {
        val pipe = Pipe(Line(Vec3.ZERO, Vec3.X), radius, plane, 0.0)
        val sum = assertNotNull(pipe.ringIntegral(PI / 2, Vec2(major, 0.0), forward = false))
        val area = PI * radius / 2
        val moment = radius * radius * radius / 3
        assertEquals(area, sum.area, fit)
        assertEquals(-radius * area / 3, sum.volume, fit)
        assertEquals(0.0, sum.facing.distanceTo(Vec3(0.0, -radius, -radius)), fit)
        assertEquals(0.0, sum.moment.distanceTo(Vec3(0.0, -moment, -moment)), fit)
        assertEquals(0.0, sum.surfaceMoment.distanceTo(Vec3(major * area, radius * radius, radius * radius)), fit)
    }

    @Test
    fun aTinyArcAtTheOriginKeepsItsMomentByTheOriginalRule() {
        val wall = Plane(Frame.fromZ(Vec3.ZERO, Vec3.X))
        val pipe = Pipe(Line(Vec3(-10000.0, 0.0, 0.0), Vec3.Z), 10000.0, wall, -PI)
        assertNull(pipe.ringIntegral(0.0, Vec2(0.0, 0.0001), forward = true))
    }

    @Test
    fun aTinyArcBesideAFoldKeepsItsAreaByTheOriginalRule() {
        val wall = Plane(Frame.fromZ(Vec3.ZERO, Vec3.X))
        val pipe = Pipe(Circle(Frame.WORLD, 1.0), 1.0 - 1.0 / (1L shl 40), wall, -PI)
        assertNull(pipe.ringIntegral(-1e-5, Vec2(0.0, 1e-5), forward = true))
    }

    @Test
    fun aReferenceNearlyNormalToTheSpineKeepsTheOriginalRule() {
        val direction = Vec3(Tolerance.DEFAULT.angular, 0.0, 1.0).normalized()
        val pipe = Pipe(Line(Vec3.ZERO, direction), radius, plane, -PI)
        assertNull(pipe.ringIntegral(0.0, Vec2(0.0, PI), forward = true))
    }

    @Test
    fun aPipeThatCanFoldKeepsTheOriginalRule() {
        val pipe = Pipe(Circle(Frame.WORLD, radius), major, plane, -PI)
        assertNull(pipe.ringIntegral(0.0, Vec2(0.0, PI), forward = true))
    }
}
