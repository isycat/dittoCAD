package dittocad.kernel

import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RepeatedRingBoundTest {
    private val plane = Plane(Frame.WORLD)
    private val radius = 1.1
    private val reach = 1e-4
    private val outside = Vec3.X * (1.0 + radius)
    private val folded = Vec3.X * (1.0 - radius)

    // The tail starts beyond the query box, with the same circular arc leading up to it.
    private fun pipe(extra: Int): Pipe {
        val angles = (0..48).map { PI * it / 64 } + (1..extra).map { 3 * PI / 4 + PI * it / (8 * extra) }
        val trace = Trace(
            angles.map { Vec3(cos(it), sin(it), 0.0) },
            angles.map { Vec3(-sin(it), cos(it), 0.0) },
            false,
            List(angles.lastIndex) { 1.0 },
        )
        return Pipe(IntersectionCurve(Sphere(Frame.WORLD, 1.0), plane, trace), radius, plane, -PI)
    }

    @Test
    fun aRepeatedBallReadsNoMoreChords() {
        fun reads(extra: Int): Long {
            val pipe = pipe(extra)
            val point = Vec3.X + Vec3.Z * radius
            val before = TraceWork.chordsRead
            val bound = pipe.curvatureBound(point, reach)
            assertTrue(bound.isFinite())
            val read = TraceWork.chordsRead - before
            assertTrue(read > 0L)
            repeat(extra) { assertEquals(bound, pipe.curvatureBound(point.copy(), reach)) }
            assertEquals(read, TraceWork.chordsRead - before)
            return read
        }

        assertEquals(reads(10), reads(1_000))
    }

    @Test
    fun centreReachAndPipeRadiusEachChangeTheBound() {
        val pipe = pipe(10)
        val out = pipe.curvatureBound(outside, reach)
        assertEquals(1.0 / radius, out, reach)
        assertEquals(Double.POSITIVE_INFINITY, pipe.curvatureBound(folded, reach))
        assertEquals(out, pipe.curvatureBound(outside, reach))
        assertEquals(Double.POSITIVE_INFINITY, pipe.curvatureBound(outside, 2 * radius))
        assertEquals(out, pipe.curvatureBound(outside, reach))
        val wider = pipe.copy(radius = 2 * radius)
        assertEquals(1.0 / wider.radius, wider.curvatureBound(outside, reach), reach)
        assertEquals(out, pipe.curvatureBound(outside, reach))
    }
}
