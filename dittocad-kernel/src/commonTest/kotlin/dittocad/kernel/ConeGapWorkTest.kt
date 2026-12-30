package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ConeGapWorkTest {
    @Test
    fun aCountersinkInsideARingLeavesTheSameGapBesideOtherParts() {
        val small = work(10)
        assertTrue(small.first > 0L && small.second > 0L)
        assertEquals(small, work(1000))
    }

    private fun work(count: Int): Pair<Long, Long> {
        forgetLately()
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val profile = Profile.polygon(listOf(Vec2(0.0, -0.4), Vec2(4.92, -0.4), Vec2(5.08, 0.4), Vec2(0.0, 0.4)))
        val tool = Solids.revolve(profile, frame, axis, TWO_PI, "cone").orThrow()
        val ring = Profile.circle(1.7, Vec2(7.2, 0.0))
        val rim = Solids.revolve(ring, frame.copy(origin = Vec3.X * 0.2), axis, TWO_PI, "ring").orThrow()
        val rest = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "idle$it").faces }
        val stock = Body(rim.faces + rest)
        val pairs = BooleanWork.pairs
        val cells = TracingWork.cells
        val left = Booleans.subtract(stock, tool).orThrow()
        val work = BooleanWork.pairs - pairs to TracingWork.cells - cells
        assertTrue(BodyCheck.findingsSince(left, listOf(stock), Tolerance.DEFAULT).isEmpty())
        assertSame(rest.last(), left.faceCalled(rest.last().name))
        assertEquals(stock.faces.map { it.name }, left.faces.map { it.name })
        assertNear(rim.properties.volume + count, left.properties.volume)
        return work
    }
}
