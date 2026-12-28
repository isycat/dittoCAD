package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Began
import dittocad.kernel.construct.DraftCornerWork
import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DraftCornerReuseTest {
    private val fit = Tolerance.DEFAULT
    private val walls = setOf(FaceName("bar.side1"), FaceName("bar.side4"))

    // The bevel on the right disappears. The lower corners on the left still have their original edges.
    private fun bar(): Body {
        val section = listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(4.0, 3.75), Vec2(3.75, 4.0), Vec2(0.0, 4.0))
        return Solids.extrude(Profile.polygon(section), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), 2.0, "bar").orThrow()
    }

    @Test
    fun closingTheBevelKeepsTheSearchesAtTheOtherEnd() {
        val alone = bar()
        val searches = DraftCornerWork.searches
        val reused = DraftCornerWork.reused
        val made = Resurfacing(alone, DraftMove(walls, atan(0.25), Frame.WORLD, fit), fit).result()
        assertTrue(DraftCornerWork.searches > searches)
        assertTrue(DraftCornerWork.reused > reused)
        assertEquals(6, made.faces.size)
        assertEquals(24.0, MassProperties.of(made).volume, fit.linear)
        assertEquals(emptyList(), BodyCheck.findings(made))
    }

    @Test
    fun theOtherSolidsAddNoCornerSearches() {
        fun work(count: Int): Pair<Long, Long> {
            val others = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val stock = Body(bar().faces + others.flatMap { it.faces })
            val searches = DraftCornerWork.searches
            val reused = DraftCornerWork.reused
            val made = Resurfacing(stock, DraftMove(walls, atan(0.25), Frame.WORLD, fit), fit).result()
            assertEquals(stock.faces.size - 1, made.faces.size)
            assertTrue(DraftCornerWork.reused > reused)
            return DraftCornerWork.searches - searches to DraftCornerWork.reused - reused
        }
        assertEquals(work(10), work(1000))
    }

    @Test
    fun theSameEdgesUnderAnotherSlopeOrFitNeedFreshSearches() {
        val block = box(4.0, 4.0, 4.0)
        val began = Began(block)
        fun move(slope: Double) = DraftMove(setOf(FaceName("box.side0")), atan(slope), Frame.WORLD, fit)
        fun volume(draft: DraftMove, tolerance: Tolerance = fit) =
            MassProperties.of(Resurfacing(block, draft, tolerance, began = began).result()).volume
        val first = move(0.25)
        assertEquals(56.0, volume(first), fit.linear)
        val reused = DraftCornerWork.reused
        assertEquals(56.0, volume(first), fit.linear)
        assertTrue(DraftCornerWork.reused > reused)
        val held = DraftCornerWork.reused
        val second = move(0.5)
        assertEquals(48.0, volume(second), fit.linear)
        assertEquals(48.0, volume(second, fit.copy(linear = fit.linear * 2)), fit.linear)
        assertEquals(held, DraftCornerWork.reused)
    }
}
