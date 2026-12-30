package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.passedBy
import dittocad.kernel.blend.passedBySmaller
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NarrowFacesWorkTest {
    private fun boxWithOneSmallRound(): Body {
        val block = Solids.box(Vec3(BLOCK_X, BLOCK_Y, BLOCK_Z), "block").orThrow()
        val frontTop = block.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y) <= 1e-6 && abs(edge.midpoint.z - BLOCK_Z) <= 1e-6
        }
        return Blends.fillet(block, listOf(frontTop), SMALL_ROUND, "r").orThrow()
    }

    @Test
    fun passedBySkipsContactCallbackWithoutSmoothFarRimAndScalesLocally() {
        fun measured(unrelated: Int): Pair<Int, Long> {
            val base = Solids.box(Vec3(BLOCK_X, BLOCK_Y, BLOCK_Z), "base").orThrow()
            val boxes = (0 until unrelated).flatMap { i ->
                Solids.box(Vec3(1.0, 1.0, 1.0), "u$i", Frame(Vec3(OFFSET_X + i * SPACING, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow().faces
            }
            val stock = Body(base.faces + boxes)
            val edge = stock.edges.first { e ->
                e.curve is Line && abs(e.midpoint.z - BLOCK_Z) <= 1e-6 && e.midpoint.x < BLOCK_X
            }
            var contactCalls = 0
            val cellsBefore = TracingWork.cells
            val passed = stock.passedBy(edge, LARGE_ROUND, listOf(edge), Tolerance.DEFAULT) {
                contactCalls++
                error("contactOn should not run when no adjacent face has a smooth far rim")
            }
            assertNull(passed)
            return contactCalls to (TracingWork.cells - cellsBefore)
        }
        val small = measured(SMALL_DOC)
        assertEquals(0 to 0L, small)
        assertEquals(small, measured(LARGE_DOC))
    }

    @Test
    fun smallerOnlySkipsContactCallbackWhenSmoothRimIsLargerThanFillet() {
        val stock = boxWithOneSmallRound()
        val backTop = stock.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y - BLOCK_Y) <= 1e-6 && abs(edge.midpoint.z - BLOCK_Z) <= 1e-6
        }
        var calls = 0
        val passed = stock.passedBySmaller(backTop, SMALL_ROUND / 2.0, listOf(backTop), Tolerance.DEFAULT) {
            calls++
            error("contactOn should not run when the smooth rim cylinder is not smaller than the fillet")
        }
        assertNull(passed)
        assertEquals(0, calls)
    }

    @Test
    fun passedByFindsSmoothSmallerRoundWhenContactPassesStrip() {
        val stock = boxWithOneSmallRound()
        val backTop = stock.edges.single { edge ->
            edge.curve is Line && abs(edge.midpoint.y - BLOCK_Y) <= 1e-6 && abs(edge.midpoint.z - BLOCK_Z) <= 1e-6
        }
        val top = stock.faces.single { it.name == FaceName("block.top") }
        assertTrue(top.surface is Plane)
        val passed = assertNotNull(
            stock.passedBySmaller(backTop, LARGE_ROUND, listOf(backTop), Tolerance.DEFAULT) { strip ->
                if (strip === top) Vec3(BLOCK_X / 2.0, -1.0, BLOCK_Z) else null
            },
        )
        assertTrue(passed.smaller)
        assertTrue(passed.beyond.surface is Cylinder)
        assertEquals(emptyList(), BodyCheck.findings(stock))
    }

    private companion object {
        const val BLOCK_X = 10.0
        const val BLOCK_Y = 4.0
        const val BLOCK_Z = 6.0
        const val SMALL_ROUND = 1.0
        const val LARGE_ROUND = 2.0
        const val OFFSET_X = 50.0
        const val SPACING = 3.0
        const val SMALL_DOC = 10
        const val LARGE_DOC = 1_000
    }
}
