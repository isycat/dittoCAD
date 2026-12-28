package dittocad.kernel

import dittocad.kernel.blend.holdingPartsOf
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.edgesMeeting
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShortRimTest {
    private val fit = Tolerance.DEFAULT
    private val hub = cylinder(10.0, 2.0)
    private val rim = hub.edges.single { it.curve is Circle && it.midpoint.z == 2.0 }
    private val tool = box(2.0, 0.2, 2.0, Vec3(9.0, -0.1, 1.0))
    private val cut = Booleans.subtractSeeingTaken(hub, tool).orThrow()

    @Test
    fun aShortCutAcrossTheSeamHoldsBothEndsButNoneOfTheRest() {
        val (left, taken) = cut
        val rest = left.edges.single { it.curve === rim.curve }
        val ends = taken.single().edges.filter { it.curve === rim.curve }
        assertEquals(2, ends.size)
        assertEquals(listOf(0), taken.holdingPartsOf(rim, fit))
        assertTrue(taken.holdingPartsOf(rest, fit).isEmpty())
        ends.forEach { assertTrue(listOf(left).holdingPartsOf(it, fit).isEmpty()) }
    }

    @Test
    fun onlyEdgesAtTheRimAreCandidates() {
        fun candidates(count: Int): Int {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0 + it * 2.0, 0.0, 0.0), "other$it") }
            val lump = Body(cut.second.single().faces + others.flatMap { it.faces })
            assertEquals(listOf(0), listOf(lump).holdingPartsOf(rim, fit))
            return lump.edgesMeeting(rim.bounds, fit.linear).size
        }
        val near = candidates(10)
        assertTrue(near > 0)
        assertEquals(near, candidates(1000))
    }
}
