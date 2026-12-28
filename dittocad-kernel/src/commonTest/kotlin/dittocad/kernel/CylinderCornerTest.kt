package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CylinderCornerTest {
    private val tool = box(15.0, 15.0, 15.0, Vec3(0.0, 0.0, -15.0), "tool")
    private val top = rounded(Vec3(0.0, 7.5, 0.0), 2.0, "top")

    private fun rounded(at: Vec3, radius: Double, name: String): Body =
        Blends.fillet(tool, listOf(tool.edges.single { it.midpoint == at }), radius, name).orThrow()

    private fun remove(y: Double, radius: Double, count: Int): Long {
        val stock = box(15.0, 17.0, 16.0, Vec3(-5.0, if (y == 0.0) -5.0 else 3.0, -12.0), "stock")
        val cap = box(17.0, 17.0, 15.0, Vec3(-1.0, -1.0, -16.0), "cap")
        val side = rounded(Vec3(0.0, y, -7.5), radius, "side")
        fun cut(shape: Body) = Booleans.subtract(stock, Booleans.intersect(shape, cap).orThrow()).orThrow()
        val expected = cut(top)
        val both = cut(Booleans.intersect(top, side).orThrow())
        val pick = both.faces.single { it.name.value.startsWith("side") }.name
        val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0 + it * 2.0, 0.0, 0.0), "other$it") }
        val body = Body(both.faces + others.flatMap { it.faces })
        val before = MoveWork.splitMeetings
        val made = Rounds.remove(body, setOf(pick)).orThrow()
        val meetings = MoveWork.splitMeetings - before
        val result = if (count == 0) checkedProperties(made) else made.properties
        assertNear(expected.properties.volume + count, result.volume)
        assertNear(expected.properties.area + count * 6.0, result.area)
        assertEquals(expected.faces.size + count * 6, made.faces.size)
        return meetings
    }

    @Test
    fun bothEndsKeepTheSameSideOfTheCylinder() {
        listOf(0.0, 15.0).forEach { y ->
            remove(y, 2.0, 0)
            remove(y, 3.0, 0)
        }
    }

    @Test
    fun theEndReadsOnlyItsOwnCorner() {
        val near = remove(15.0, 3.0, 10)
        assertTrue(near > 0)
        assertEquals(near, remove(15.0, 3.0, 1000))
    }
}
