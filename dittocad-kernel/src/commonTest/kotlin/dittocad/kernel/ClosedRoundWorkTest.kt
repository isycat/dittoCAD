package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ClosedRoundWorkTest {
    private val sharp = box(4.0, 3.0, 2.0, Vec3.ZERO, "block")
    private val edge = sharp.edges.first { it.startVertex.position.z != it.endVertex.position.z }
    private val rounded = Blends.fillet(sharp, listOf(edge), 0.1, "round").orThrow()
    private val round = Rounds.of(rounded).single()

    private fun work() = listOf(RoundWork.removals, RoundWork.closings, Booleans.runs)

    @Test
    fun aPullPastTheSharpEdgeTakesTheChainOffOnce() {
        fun counted(count: Int): List<Long> {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + 2.0 * it), "far$it").faces }
            val stock = Body(rounded.faces + others)
            val before = RoundWork.removals
            val first = Shells.moveFace(stock, round.face, 0.5).orThrow()
            assertEquals(1L, RoundWork.removals - before)
            assertNull(first.faceCalled(round.face))
            val started = work()
            val next = Shells.moveFace(stock, round.face, 0.75).orThrow()
            val delta = work().zip(started, Long::minus)
            assertTrue(delta.all { it == 0L })
            assertSame(others.last(), next.faceCalled(others.last().name))
            val local = Body(next.faces - others.toSet())
            assertEquals(sharp.faces.map { it.name }.toSet(), local.faces.map { it.name }.toSet())
            assertEquals(sharp.properties.volume, checkedProperties(local).volume, Tolerance.DEFAULT.linear)
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }

    @Test
    fun aDifferentToleranceOrBodyNeedsItsOwnRemoval() {
        val fit = Tolerance.DEFAULT
        val looser = fit.copy(linear = fit.linear * 2)
        val before = RoundWork.removals
        Shells.moveFace(rounded, round.face, 0.5, fit).orThrow()
        Shells.moveFace(rounded, round.face, 0.55, looser).orThrow()
        Shells.moveFace(Body(rounded.faces), round.face, 0.55, looser).orThrow()
        assertEquals(3L, RoundWork.removals - before)
        val near = Shells.moveFace(rounded, round.face, round.closesAt / 2.0, fit).orThrow()
        assertNotNull(near.faceCalled(round.face))
        assertEquals(round.radius / 2, Rounds.of(near).single().radius, fit.linear)
    }
}
