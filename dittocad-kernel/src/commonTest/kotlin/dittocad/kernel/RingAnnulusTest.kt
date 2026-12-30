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

class RingAnnulusTest {
    private val radius = 1.1
    private val reach = 1e-4

    private fun pipe(angles: List<Double>): Pipe {
        val trace = Trace(
            angles.map { Vec3(cos(it), sin(it), 0.0) },
            angles.map { Vec3(-sin(it), cos(it), 0.0) },
            false,
            List(angles.lastIndex) { 1.0 },
        )
        val plane = Plane(Frame.WORLD)
        return Pipe(IntersectionCurve(Sphere(Frame.WORLD, 1.0), plane, trace), radius, plane, -PI)
    }

    @Test
    fun aDistantArcInsideTheSearchBoxAddsNoChords() {
        val local = (0..16).map { PI * it / 64 }
        val point = Vec3.X + Vec3.Z * radius
        val expected = pipe(local).curvatureBound(point, reach)
        assertTrue(expected.isFinite())

        fun reads(extra: Int): Long {
            val pipe = pipe(local + (1..extra).map { PI / 4 + PI * it / (8 * extra) })
            val before = TraceWork.chordsRead
            assertEquals(expected, pipe.curvatureBound(point, reach))
            val near = TraceWork.chordsRead - before
            assertTrue(near > 0L)
            assertEquals(1.0 / radius, pipe.curvatureBound(Vec3.ZERO, reach), reach)
            assertEquals(near, TraceWork.chordsRead - before)
            return near
        }

        assertEquals(reads(10), reads(1_000))
    }

    @Test
    fun aFoldAtTheInnerLimitStillNeedsItsRing() {
        val path = pipe(listOf(0.0, PI / 64))
        assertEquals(Double.POSITIVE_INFINITY, path.curvatureBound(Vec3.ZERO, radius - 1.0))
    }

    @Test
    fun aRepeatedKnotKeepsTheOriginalSearch() {
        val repeated = pipe(listOf(0.0, 0.0, PI / 64))
        val before = TraceWork.chordsRead
        assertEquals(1.0 / radius, repeated.curvatureBound(Vec3.ZERO, reach), reach)
        assertEquals(2L, TraceWork.chordsRead - before)
    }

    @Test
    fun aCoarseChordInsideTheRingStillRefusesTheBound() {
        val pipe = pipe(listOf(0.0, PI / 16))
        assertEquals(Double.POSITIVE_INFINITY, pipe.curvatureBound(Vec3.ZERO, reach))
    }
}
