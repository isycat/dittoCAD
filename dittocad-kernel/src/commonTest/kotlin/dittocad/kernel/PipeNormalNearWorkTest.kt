package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.normalNear
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A constant-radius [Pipe]'s normal at the point nearest [p] lies radially off its spine, orthogonal to the spine's
 * tangent: computing it directly in [normalNear] matches `normal(parameters(p))` without touching the pipe's
 * reference surface (avoiding global B-spline nearest searches on every gradient evaluation).
 */
class PipeNormalNearWorkTest {
    private fun referenceSpline(spans: Int): BSplineSurface {
        val knotsU = List(4) { 0.0 } + (1 until spans).map { it.toDouble() } + List(4) { spans.toDouble() }
        val knotsV = listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0)
        val net = List(spans + 3) { i ->
            (0..3).map { j -> Vec3(i * 2.0, j * 2.0 - 3.0, -3.0 + 0.1 * sin(i.toDouble())) }
        }
        return BSplineSurface(3, 3, knotsU, knotsV, net)
    }

    @Test
    fun pipeNormalNearMatchesNormalOfParametersAcrossPoints() {
        val reference = referenceSpline(SMALL_SPANS)
        val circlePipe = Pipe(Circle(Frame.WORLD, CIRCLE_R), PIPE_R, reference, 0.0)
        val linePipe = Pipe(Line(Vec3.ZERO, Vec3.X), PIPE_R, reference, 0.0)
        for (k in 0 until SAMPLES) {
            val angle = 2.0 * PI * k / SAMPLES
            val phi = 2.0 * PI * (k * 3 % SAMPLES) / SAMPLES
            val onCircle = Vec3((CIRCLE_R + PIPE_R * cos(phi)) * cos(angle), (CIRCLE_R + PIPE_R * cos(phi)) * sin(angle), PIPE_R * sin(phi))
            val fastCircle = assertNotNull(circlePipe.normalNear(onCircle))
            val refCircle = circlePipe.normal(circlePipe.parameters(onCircle))
            assertTrue(fastCircle.distanceTo(refCircle) <= MATCH_TOL, "circle pipe normal mismatch: $fastCircle vs $refCircle")

            val onLine = Vec3(k * 0.5, PIPE_R * cos(phi), PIPE_R * sin(phi))
            val fastLine = assertNotNull(linePipe.normalNear(onLine))
            val refLine = linePipe.normal(linePipe.parameters(onLine))
            assertTrue(fastLine.distanceTo(refLine) <= MATCH_TOL, "line pipe normal mismatch: $fastLine vs $refLine")
        }
    }

    @Test
    fun pipeGradientDoesNotSearchReferenceBSplineSurface() {
        fun measured(spans: Int): Long {
            val reference = referenceSpline(spans)
            val pipe = Pipe(Circle(Frame.WORLD, CIRCLE_R), PIPE_R, reference, 0.0)
            val before = reference.searches
            repeat(SAMPLES) { k ->
                val angle = 2.0 * PI * k / SAMPLES
                val p = Vec3((CIRCLE_R + PIPE_R) * cos(angle), (CIRCLE_R + PIPE_R) * sin(angle), 0.2)
                pipe.gradient(p)
            }
            return reference.searches - before
        }
        assertEquals(0L, measured(SMALL_SPANS), "pipe.gradient must not search the reference B-spline")
        assertEquals(0L, measured(LARGE_SPANS), "pipe.gradient work must remain zero at 1,000 spans")
    }

    private companion object {
        const val CIRCLE_R = 6.0
        const val PIPE_R = 0.5
        const val SAMPLES = 24
        const val MATCH_TOL = 1e-12
        const val SMALL_SPANS = 10
        const val LARGE_SPANS = 1_000
    }
}
