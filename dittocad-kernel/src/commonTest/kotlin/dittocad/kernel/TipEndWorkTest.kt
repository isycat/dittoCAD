package dittocad.kernel

import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.blend.MadeUpEnds
import dittocad.kernel.blend.OverRims
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.TipEnd
import dittocad.kernel.blend.TipEndWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TipEndWorkTest {
    private fun makeBox(size: Vec3, at: Vec3, name: String) = Solids.box(size, name, Frame(at, Vec3.X, Vec3.Y)).orThrow()

    private fun slottedLedge(): Body {
        val block = makeBox(Vec3(LONG * 2, WIDE + DEEP, DEEP * 2), Vec3(-LONG, -DEEP, 0.0), "block")
        val ledge = Booleans.subtract(block, makeBox(Vec3(LONG * 4, WIDE * 2, DEEP * 2), Vec3(-LONG * 2, 0.0, DEEP), "above")).orThrow()
        val end = Solids.cylinder(ROUND, DEEP * 3, "end", Frame(Vec3(0.0, ROUND, -DEEP), Vec3.X, Vec3.Y)).orThrow()
        val slot = makeBox(Vec3(LONG * 2, ROUND * 2, DEEP * 3), Vec3(-LONG * 2, 0.0, -DEEP), "slot")
        return Booleans.subtract(Booleans.subtract(ledge, slot).orThrow(), end).orThrow()
    }

    private fun Body.foot(): Edge = edges.single { edge ->
        listOf(edge.startVertex, edge.endVertex).all { abs(it.position.y) <= 1e-9 && abs(it.position.z - DEEP) <= 1e-9 }
    }

    private fun withUnrelated(base: Body, count: Int): Body {
        val extras = (1..count).flatMap { index ->
            makeBox(Vec3(1.0, 1.0, 1.0), Vec3(100.0 + index * 2.0, 0.0, 0.0), "box$index").faces
        }
        return Body(base.faces + extras)
    }

    @Test
    fun tipStripEdgeLookupDoesNotGrowWithUnrelatedSolids() {
        val base = slottedLedge()
        val baseVolume = checkedProperties(base).volume
        fun measured(count: Int): Int {
            val stock = withUnrelated(base, count)
            TipEndWork.reset()
            val made = assertNotNull(TipEnd(stock, listOf(stock.foot()), RADIUS, "fillet", Tolerance.DEFAULT).made())
            val checked = TipEndWork.edgesChecked
            assertTrue(checked > 0)
            assertEquals(stock.faces.size + 2, made.faces.size)
            assertEquals(ADDED, checkedProperties(made).volume - (baseVolume + count), ADDED / 1000)
            assertTrue(BodyCheck.findingsSince(made, listOf(stock), Tolerance.DEFAULT).isEmpty())
            return checked
        }
        assertEquals(measured(10), measured(1_000))
    }

    @Test
    fun splitCapIsKeptAndRollSurfaceIsBuiltOnce() {
        val base = slottedLedge()
        fun measured(count: Int): Long {
            val stock = withUnrelated(base, count)
            val foot = stock.foot()
            val tol = Tolerance.DEFAULT
            val fit = tol.over(stock)
            val tip = listOf(foot.startVertex, foot.endVertex).minBy { it.position.x }
            val overs = assertNotNull(OverRims.of(stock, listOf(foot), RADIUS, "fillet", fit, tip = tip))
            val roll = overs.rolls.values.single()
            assertSame(overs.surfaceOf(roll), overs.surfaceOf(roll))
            val split = if (roll.edge.startVertex === tip) roll.edge.endVertex else roll.edge.startVertex
            val rest = overs.edges - roll.edge
            val flat = assertNotNull(CarriedCut.of(overs.body, rest, Section.Round(RADIUS), "fillet", tol, steps = setOf(split)))
            val before = MoveWork.closings
            val left = MadeUpEnds(overs.body, rest, RADIUS, "fillet", tol).off(flat, keep = setOf(split))
            val closings = MoveWork.closings - before
            assertEquals(0L, closings)
            assertEquals(flat.faces.size, left.faces.size)
            return closings
        }
        assertEquals(measured(10), measured(1_000))
    }

    private companion object {
        const val LONG = 6.0
        const val WIDE = 20.0
        const val DEEP = 5.0
        const val ROUND = 6.25
        const val RADIUS = 0.5
        const val ADDED = 0.237512
    }
}
