package dittocad.kernel

import dittocad.kernel.check.footRate
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Easing
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Framed
import dittocad.kernel.geometry.Harmonic
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.boxOver
import dittocad.kernel.geometry.framed
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Allocation-byte ceilings for hot math, analytic framing, curve projection, harmonic root-finding, eased pipe
 * curvature, B-spline box clipping, and on-surface foot-rate checks.
 */
@Alone
class CurvePipeAndRootsGarbageJvmTest {
    private val frame = Frame.fromZ(Vec3(1.0, -2.0, 0.5), Vec3(1.0, 2.0, 3.0))

    private fun allocated(): Long =
        (ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean).getThreadAllocatedBytes(Thread.currentThread().id)

    private fun bytesPerCall(calls: Int, body: () -> Unit): Double {
        repeat(WARMUP) { body() }
        val before = allocated()
        repeat(calls) { body() }
        return (allocated() - before).toDouble() / calls
    }

    @Test
    fun matrixFormReachAlongAndAabbHashMakeNothing() {
        val m = Matrix3(Vec3(2.0, 0.5, -0.3), Vec3(0.5, 3.0, 0.4), Vec3(-0.3, 0.4, 1.5))
        val v = Vec3(1.2, -0.8, 2.1)
        val box = Aabb(-1.0, -2.0, -3.0, 4.0, 5.0, 6.0)
        val origin = Vec3(0.5, -0.25, 1.0)
        val dir = Vec3(1.0, -2.0, 3.0).normalized()
        var sink = 0.0
        val each = bytesPerCall(CALLS) {
            sink += m.form(v) + box.reachAlong(origin, dir) + box.hashCode()
        }
        assertTrue(sink.isFinite())
        assertTrue(each < 1.0, "$each bytes per form + reachAlong + hashCode")
    }

    @Test
    fun framedAnalyticSurfacesAndOnSurfaceFootRateMakeNothing() {
        val surfaces: List<Surface> = listOf(
            Plane(frame),
            Cylinder(frame, 3.0),
            Cone(frame, 2.0, 0.4),
            Sphere(frame, 4.0),
            Torus(frame, 5.0, 1.2),
        )
        val uv = Vec2(1.2, 0.4)
        val points = surfaces.map { it.point(uv) }
        val rate = Vec3(0.3, 0.7, -0.5)
        val buf = DoubleArray(Framed.SIZE)
        var sink = 0.0
        val each = bytesPerCall(CALLS) {
            for (i in surfaces.indices) {
                surfaces[i].framed(uv.x, uv.y, buf)
                sink += buf[0] + buf[3] + buf[6]
                if (surfaces[i].footRate(uv, points[i], rate) != null) sink += 1.0
            }
        }
        assertTrue(sink.isFinite())
        assertTrue(each < 1.0, "$each bytes per 5 framed + footRate calls")
    }

    @Test
    fun ellipseAndParabolaParameterMakeNothing() {
        val ellipse = Ellipse(frame, 5.0, 1.5)
        val parabola = Parabola(Vec3.ZERO, Vec3(2.0, 3.0, 1.0), Vec3(5.0, -1.0, 2.0))
        val pe = ellipse.point(0.7) + frame.x * 0.3
        val pp = parabola.point(0.4) + Vec3(0.1, -0.2, 0.3)
        var sink = 0.0
        val each = bytesPerCall(CALLS) {
            sink += ellipse.parameter(pe) + parabola.parameter(pp)
        }
        assertTrue(sink.isFinite())
        assertTrue(each < 1.0, "$each bytes per ellipse + parabola parameter")
    }

    @Test
    fun easedPipeCurvatureMakesNothing() {
        val law = Easing(1.4, 2.2, 0.0, 6.0)
        val spine = EasedSpine(Line(Vec3.ZERO, Vec3.X), Vec3(0.0, 1.0, 1.0), 0.0, law, 0.0..6.0)
        val canal = Pipe(spine, law.from, Plane(Frame.WORLD), 0.0, law = law)
        val probe = canal.point(Vec2(3.0, 1.1))
        assertTrue(canal.easedCurvature(probe, 1.5) > 0.0)
        var sink = 0.0
        val each = bytesPerCall(CALLS) {
            sink += canal.easedCurvature(probe, 1.5)
        }
        assertTrue(sink > 0.0)
        assertTrue(each < 1.0, "$each bytes per easedCurvature query")
    }

    @Test
    fun harmonicZerosAndSplineBoxOverStayTightlyBounded() {
        val harmonic = Harmonic(0.15, 0.8, -0.3, 0.25, 0.1)
        var count = 0
        val harmonicEach = bytesPerCall(SMALL_CALLS) {
            count += harmonic.zeros().size
        }
        assertTrue(count > 0)
        assertTrue(harmonicEach <= HARMONIC_BYTES, "$harmonicEach bytes per Harmonic.zeros()")
        val patch = rationalPatch()
        var sum = 0.0
        val clipEach = bytesPerCall(SMALL_CALLS) {
            val box = patch.boxOver(2.2, 2.8, 0.2, 0.8)
            if (box != null) sum += box.maxX
        }
        assertTrue(sum.isFinite())
        assertTrue(clipEach <= BOX_OVER_BYTES, "$clipEach bytes per BSplineSurface.boxOver")
    }

    private fun rationalPatch(): BSplineSurface {
        val spans = 8
        val knotsU = List(4) { 0.0 } + (1 until spans).map { it.toDouble() } + List(4) { spans.toDouble() }
        val knotsV = listOf(0.0, 0.0, 1.0, 1.0)
        val rows = spans + 3
        val net = List(rows) { r ->
            val x = r.toDouble()
            listOf(Vec3(x, 0.0, 0.3 * sin(x)), Vec3(x, 2.0, 0.3 * cos(x)))
        }
        val weights = List(rows) { r -> listOf(1.0 + 0.1 * (r % 3), 1.0 + 0.05 * (r % 2)) }
        return BSplineSurface(3, 1, knotsU, knotsV, net, weights)
    }

    private companion object {
        const val WARMUP = 15_000
        const val CALLS = 5000
        const val SMALL_CALLS = 1000
        const val HARMONIC_BYTES = 512.0
        const val BOX_OVER_BYTES = 128.0
    }
}
