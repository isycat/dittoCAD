package dittocad.kernel

import dittocad.kernel.diagnostics.unlessDropped
import dittocad.kernel.diagnostics.wanting
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.DisplacingWork
import dittocad.kernel.geometry.NetDisplacements
import dittocad.kernel.geometry.displaced
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RimCorrectionsTest {
    private fun patch(spans: Int): BSplineSurface {
        val knots = listOf(0.0, 0.0) + (0..spans).map(Int::toDouble) + List(2) { spans.toDouble() }
        val net = List(spans + 2) { i -> List(3) { j -> Vec3(i.toDouble(), j.toDouble(), i * j * 0.01) } }
        return BSplineSurface(
            2,
            2,
            knots,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            net,
            List(net.size) { listOf(1.0, 0.75, 1.0) },
        )
    }

    private val rim = listOf(Vec2(0.0, 0.0), Vec2(0.5, 0.0), Vec2(1.0, 0.0), Vec2(0.0, 0.0))
    private val ribbon = listOf(Vec2(0.25, 0.25), Vec2(0.75, 0.25))
    private val samples = rim + ribbon

    @Test
    fun changingTheRimCorrectionsFactorsOnlyOnce() {
        val expected = corrections(10)
        assertTrue(expected > 0)
        assertEquals(expected, corrections(1000))
    }

    private fun corrections(count: Int): Long {
        var current = patch(1)
        val before = DisplacingWork.steps
        val system = NetDisplacements(current, samples)
        val setup = DisplacingWork.steps - before
        repeat(count) { i ->
            val by = List(rim.size) { Vec3.ZERO } + ribbon.map { Vec3(it.x, -it.x, it.y) / (i + 1.0) }
            val fresh = current.displaced(samples.zip(by)) { Vec3.ZERO }
            val start = DisplacingWork.steps
            current = system.moved(current, by) { Vec3.ZERO }
            assertEquals(0L, DisplacingWork.steps - start)
            assertEquals(fresh.net, current.net)
        }
        return setup
    }

    @Test
    fun untouchedSpansAddNoFactorWorkAndKeepTheirControls() {
        val steps = listOf(10, 1000).map { count ->
            val patch = patch(count)
            val before = DisplacingWork.steps
            val system = NetDisplacements(patch, samples)
            val moved = system.moved(patch, samples.map { Vec3.Z }) { Vec3.ZERO }
            val work = DisplacingWork.steps - before
            assertEquals(patch.net.last(), moved.net.last())
            assertTrue(moved.point(rim.first()).distanceTo(patch.point(rim.first()) + Vec3.Z) < 1e-9)
            work
        }
        assertTrue(steps.first() > 0)
        assertEquals(steps.first(), steps.last())
    }

    @Test
    fun aChangedWeightNeedsANewFitAndARepeatedSolveStillCancels() {
        val source = patch(1)
        val system = NetDisplacements(source, samples)
        val by = samples.map { Vec3.Z }
        assertFailsWith<IllegalArgumentException> { system.moved(source.copy(weights = null), by) { Vec3.ZERO } }
        assertNull(unlessDropped { wanting({ false }) { system.moved(source, by) { Vec3.ZERO } } })
    }
}
