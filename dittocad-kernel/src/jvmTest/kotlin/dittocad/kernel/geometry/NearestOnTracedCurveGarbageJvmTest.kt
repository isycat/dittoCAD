package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A ball rolled along a curve where two surfaces meet sweeps a tube round it, and every point a trace across that tube
 * steps to is found on the curve: Newton's steps along it, each asking how both surfaces bend there. Each step made a
 * matrix for each surface's bend, vectors for every sum, pairs for its state and its numbers boxed; on the buggy that
 * was most of a collision search's garbage, near a gigabyte a second, and the pauses it brought reached the views' frames.
 * The bends are now numbers, the surfaces' gradients found once a step, and the steps loops: a fifth of that is left.
 */
@Alone
class NearestOnTracedCurveGarbageJvmTest {
    private val sheet: BSplineSurface = run {
        val knots = List(4) { 0.0 } + List(SIZE - 4) { it + 1.0 } + List(4) { SIZE - 3.0 }
        val span = SIZE - 3.0
        val net = List(SIZE) { i ->
            List(SIZE) { j ->
                val (x, y) = (i - 1.0) * 2.0 * UPRIGHT / (span - 1.0) - UPRIGHT * 1.5 to
                    (j - 1.0) * 2.0 * UPRIGHT / (span - 1.0) - UPRIGHT * 1.5
                Vec3(x, y, 0.4 * sin(i * 1.1) * cos(j * 0.8))
            }
        }
        BSplineSurface(3, 3, knots, knots, net)
    }

    private val upright = Cylinder(Frame(Vec3(0.3, -0.2, 0.0), Vec3.X, Vec3.Y), UPRIGHT)

    private val curve: IntersectionCurve =
        (
            intersect(
                upright,
                sheet,
                Tolerance.DEFAULT,
                Aabb(Vec3(-9.0, -9.0, -2.0), Vec3(9.0, 9.0, 2.0)),
            ) as SurfaceIntersection.Curves
            ).curves.filterIsInstance<IntersectionCurve>().first()

    @Test
    fun aPointBesideATracedCurveIsFoundOnItLeavingLittleBehind() {
        val span = curve.trace.lengths.last()
        val sought = List(SOUGHT) { k ->
            val t = span * ((k * 0.618034) % 1.0)
            val turn = 6.283 * ((k * 0.414214) % 1.0)
            curve.point(t) + Vec3(cos(turn), sin(turn), 0.5) * OFF
        }
        val search = { for (p in sought) sink += curve.parameter(p) }
        repeat(ROUNDS) { search() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val bytes = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        search()
        val each = (bean.getThreadAllocatedBytes(Thread.currentThread().id) - bytes) / SOUGHT
        assertTrue(each <= BYTES_EACH, "$each bytes left by each point found on the curve")
    }

    private var sink = 0.0

    private companion object {
        const val SIZE = 9
        const val UPRIGHT = 4.0
        const val OFF = 0.3
        const val SOUGHT = 5_000
        const val ROUNDS = 30

        /** 2,094 measured; 9,476 before, each step's bends as matrices, its state in pairs and its numbers boxed. */
        const val BYTES_EACH = 2_800L
    }
}
