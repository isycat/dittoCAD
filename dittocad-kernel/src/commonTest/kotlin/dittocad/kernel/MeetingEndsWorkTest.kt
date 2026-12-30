package dittocad.kernel

import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MeetingEndsWorkTest {
    @Test
    fun searchingFromTheMiddleAndBothCornersChecksEachEndOnce() {
        val fit = Tolerance.DEFAULT
        val top = FaceName("box.top")
        for (count in listOf(10, 1_000)) {
            val away = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "away$it").faces }
            val body = Body(box(6.0, 5.0, 4.0).faces + away)
            val move = OffsetMove({ if (it.name == top) 0.5 else 0.0 }, fit)
            val before = MoveWork.meetingEnds
            val raised = Resurfacing(body, move, fit).result()
            val reads = MoveWork.meetingEnds - before
            val edges = checkNotNull(raised.faceCalled(top)).edges
            assertEquals(4, edges.size)
            assertEquals(2L * edges.size, reads)
            edges.forEach { assertEquals(4.5, it.midpoint.z, fit.linear) }
            assertTrue(away.all { raised.faceCalled(it.name) === it })
        }
    }
}
