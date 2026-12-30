package dittocad.kernel

import dittocad.kernel.blend.CarriedChamfer
import dittocad.kernel.blend.Section
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MeasureWork
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChamferMeasurementTest {
    @Test
    fun carryingOneBevelMeasuresOnlyTheWallsItChanges() {
        fun points(count: Int): Long {
            forgetLately()
            val block = box(4.0, 4.0, 4.0)
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3(4.0 + it * 2.0, 0.0, 0.0), "idle$it").faces }
            val stock = Body(block.faces + others)
            val edge = block.edges.first()
            val before = MeasureWork.points
            val made = assertNotNull(CarriedChamfer.of(stock, listOf(edge), Section.Flat(0.5), "bevel", Tolerance.DEFAULT))
            val work = MeasureWork.points - before
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(stock), Tolerance.DEFAULT))
            assertSame(others.last(), made.faceCalled(others.last().name))
            assertNear(64.0 - 4.0 * 0.5 * 0.5 / 2.0 + count, made.properties.volume)
            return work
        }
        val small = points(10)
        assertTrue(small > 0)
        assertEquals(small, points(1_000))
    }
}
