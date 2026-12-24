package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.checkedShell
import dittocad.kernel.construct.unpairedEdge
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class ShellPairsTest {
    private val stock = box(4.0, 4.0, 4.0)
    private val top = stock.faces.first()

    @Test
    fun aShellRefusesBothAMissingSideAndTwoEdgesRunningTheSameWay() {
        val reversed = Face(top.surface, !top.forward, top.loops.map(Loop::reversed), top.name)
        assertNull(stock.unpairedEdge())
        for (replacement in listOf(emptyList(), listOf(reversed))) {
            val part = carriedBody(stock, mapOf(top to replacement), emptyList())
            val refused = assertIs<Outcome.Failed>(checkedShell(stock, Outcome.Done(part)))
            assertTrue(refused.failure.faces.isNotEmpty())
            assertEquals(1, refused.failure.at.size)
        }
    }

    @Test
    fun anOpenFaceBroughtInFromAnotherSolidIsChecked() {
        val extra = box(1.0, 1.0, 1.0, Vec3(6.0, 0.0, 0.0), "extra").faces.first()
        assertNull(stock.unpairedEdge())
        val part = carriedBody(stock, emptyMap(), listOf(extra))
        val refused = assertIs<Outcome.Failed>(checkedShell(stock, Outcome.Done(part)))
        assertEquals(listOf(extra.name), refused.failure.faces)
    }

    @Test
    fun anExistingBodyCheckProvesThePairsOnce() {
        assertTrue(BodyCheck.findings(stock, Tolerance.DEFAULT).isEmpty())
        assertNull(stock.unpairedEdge { fail("the whole check has already paired the edges") })
        val result = Outcome.Done(stock)
        assertSame(result, checkedShell(Body(emptyList()), result))
    }

    @Test
    fun theExitCheckReadsOnlyTheEdgesWhoseUsesChanged() {
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(stock.faces + others)
            assertNull(group.unpairedEdge())
            val fresh = Face(top.surface, top.forward, top.loops, top.name)
            val made = carriedBody(group, mapOf(top to listOf(fresh)), emptyList())
            var seen = 0
            assertNull(made.unpairedEdge { seen++ })
            assertNull(made.unpairedEdge { fail("a second check of an unchanged solid") })
            seen
        }
        assertEquals(listOf(4, 4), counts)
    }
}
