package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Conical spiral queries, line checks, similarity scaling, and crossing sines run inside tight loops. Primitive
 * arithmetic leaves zero intermediate allocations behind per call.
 */
@Alone
class GeomFinalAllocJvmTest {
    private fun bytesEach(calls: Int, run: () -> Unit): Long {
        repeat(WARMUP) { run() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val before = bean.getThreadAllocatedBytes(Thread.currentThread().id)
        run()
        return (bean.getThreadAllocatedBytes(Thread.currentThread().id) - before) / calls
    }

    @Test
    fun conicalSpiralOneLineUnitSineAndSimilarityLeaveNoGarbage() {
        val frame = Frame.fromZ(Vec3(1.0, -2.0, 0.5), Vec3(0.2, 0.3, 1.0))
        val spiral = ConicalSpiral(frame, rho = 6.0, rhoRate = 0.8, height = 1.0, heightRate = 1.2, span = 0.0..PI)
        val pts = List(ASKED) { k -> spiral.point(PI * ((k * 0.618034) % 1.0)) }

        val paramBytes = bytesEach(ASKED) {
            for (i in pts.indices) sink += spiral.parameter(pts[i])
        }
        val turnBytes = bytesEach(ASKED) {
            repeat(ASKED) { sink += spiral.turnOver(0.2, 1.4) }
        }
        val pointBytes = bytesEach(ASKED) {
            repeat(ASKED) { sink += spiral.point(1.1).x }
        }
        assertTrue(paramBytes == 0L, "$paramBytes B/call in ConicalSpiral.parameter()")
        assertTrue(turnBytes == 0L, "$turnBytes B/call in ConicalSpiral.turnOver()")
        assertTrue(pointBytes <= ONE_VECTOR_BYTES, "$pointBytes B/call in ConicalSpiral.point()")

        val knots = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val net = List(4) { i -> List(4) { j -> Vec3(i.toDouble(), j.toDouble(), 0.0) } }
        val surface = BSplineSurface(3, 3, knots, knots, net)
        val uvs = List(16) { Vec2(0.5, it / 15.0) }
        val oneLineBytes = bytesEach(ASKED) {
            repeat(ASKED) { if (surface.oneLine(uvs, 1e-6)) sink += 1.0 }
        }
        assertTrue(oneLineBytes == 0L, "$oneLineBytes B/call in BSplineSurface.oneLine()")

        val meeting = Meeting(Plane(Frame.WORLD), Plane(Frame.fromZ(Vec3.ZERO, Vec3(0.0, 1.0, 1.0))))
        val sineBytes = bytesEach(ASKED) {
            for (i in pts.indices) sink += meeting.unitSine(pts[i])
        }
        assertTrue(sineBytes == 0L, "$sineBytes B/call in Meeting.unitSine()")

        val sim = Similarity(2.0, Vec3(1.0, 2.0, 3.0))
        val simBytes = bytesEach(ASKED) {
            for (i in pts.indices) sink += sim.point(pts[i]).x
        }
        assertTrue(simBytes <= ONE_VECTOR_BYTES, "$simBytes B/call in Similarity.point()")
    }

    private var sink = 0.0

    private companion object {
        const val ASKED = 20_000
        const val WARMUP = 30
        const val ONE_VECTOR_BYTES = 56L
    }
}
