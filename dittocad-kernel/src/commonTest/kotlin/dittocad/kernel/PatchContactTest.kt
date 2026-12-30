package dittocad.kernel

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SMALLEST_CELL
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.touchesAmong
import dittocad.kernel.geometry.tracedBranches
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PatchContactTest {
    private val floor = Plane(Frame.WORLD)
    private val pitch = 1.0 / 1024
    private val across = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    // The section is z = 2(u - 1/4)² + 1/16, in units of pitch.
    private fun trough(spans: Int): BSplineSurface {
        val along = listOf(0.0) + (0..spans).map(Int::toDouble) + spans.toDouble()
        val net = listOf(3.0, -5.0, 19.0).mapIndexed { i, height ->
            (0..spans).map { j -> Vec3(i / 16.0, j.toDouble(), height / 16.0) * pitch }
        }
        return BSplineSurface(2, 1, across, along, net)
    }

    private fun cellsUntilContact(spans: Int): Long {
        val sheet = trough(spans)
        val middle = Vec3(1.0 / 32, 1.0 / 4, 1.0 / 16) * pitch
        val reach = pitch / (4 * SMALLEST_CELL)
        val region = Aabb(Vec3(0.0, 0.0, -reach), Vec3(pitch, spans * pitch, reach))
        val expected = assertFailsWith<FailureException> { touchesAmong(Meeting(floor, sheet), listOf(middle)) }
        val before = TracingWork.cells
        val actual = assertFailsWith<FailureException> { tracedBranches(floor, sheet, region, past = 0.0) }
        assertEquals(expected.failure, actual.failure)
        assertEquals(listOf(middle), actual.failure.at)
        return TracingWork.cells - before
    }

    @Test
    fun aContactThatCannotBeResolvedStopsTheSearchAtItsFirstPatch() {
        assertEquals(1L, cellsUntilContact(10))
        assertEquals(1L, cellsUntilContact(1000))
    }
}
