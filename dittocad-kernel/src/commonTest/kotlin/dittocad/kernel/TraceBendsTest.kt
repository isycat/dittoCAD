package dittocad.kernel

import dittocad.kernel.geometry.Trace
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

class TraceBendsTest {
    private fun straight(bends: List<Double>) =
        Trace(List(bends.size + 1) { Vec3.X * it.toDouble() }, List(bends.size + 1) { Vec3.X }, false, bends)

    @Test
    fun aLocalSpanAndAnEqualCeilingReadOneBendAtAnyLength() {
        for (size in listOf(10, 1000)) {
            val trace = straight(List(size) { 1.0 })
            val before = TraceWork.bendsRead
            assertEquals(1.0, trace.curvatureOver(3.125, 3.875))
            assertEquals(1L, TraceWork.bendsRead - before)
            val then = TraceWork.bendsRead
            assertEquals(1.0, trace.curvatureNear(Vec3.ZERO, size.toDouble()))
            assertEquals(1L, TraceWork.bendsRead - then)
        }
    }

    @Test
    fun endpointsIncludeTheBendsOnBothSides() {
        val trace = straight(listOf(4.0, 1.0, 8.0, 2.0))
        assertEquals(4.0, trace.curvatureOver(1.0, 1.5))
        assertEquals(8.0, trace.curvatureOver(2.0, 1.5))
        assertEquals(8.0, trace.curvatureOver(3.0, 3.0))
        assertEquals(4.0, trace.curvatureOver(-2.0, -1.0))
        assertEquals(2.0, trace.curvatureOver(5.0, 6.0))
        assertEquals(0.0, trace.curvatureNear(Vec3.Y * 20.0, 1.0))
        assertEquals(8.0, trace.curvatureNear(Vec3.X * 2.5, 1.0))
    }
}
