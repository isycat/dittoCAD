package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.DraftOutline
import dittocad.kernel.diagnostics.DroppedException
import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class DraftOutlineReuseTest {
    private val height = 8.0
    private val side = 12.0
    private val crossing = 4.0
    private val angle = PI / 60
    private val fit = Tolerance.DEFAULT
    private val block = box(side, side, height)
    private val holed = Booleans.subtract(
        block,
        box(2.0, 2.0, height * 2, Vec3(8.0, 5.0, -height / 2), "hole"),
        fit,
    ).orThrow()

    private fun top(stock: Body) = stock.faces.single { it.surface is Plane && it.normalAt(it.edges.first().midpoint).z > 0.5 }

    private fun target(turn: Double, at: Double = crossing) = Plane(Frame.fromZ(Vec3(at, 0.0, height), Vec3(-sin(turn), 0.0, cos(turn))))

    private fun expected(turn: Double, at: Double) =
        holed.properties.volume + (side * side * (side / 2 - at) - 4.0 * (9.0 - at)) * tan(turn)

    @Test
    fun aFillAfterAnEarlierCutUsesTheSameToolsAsAFreshDraft() {
        var built = 0
        fun draft(turn: Double, at: Double): Body {
            val outline = DraftOutline(holed, top(holed), fit) { built++ }
            val made = assertNotNull(outline.across(target(turn, at), true))
            assertNear(expected(turn, at), checkedProperties(made).volume)
            return made
        }
        draft(angle, side + crossing)
        assertEquals(1, built)
        draft(angle, crossing)
        assertEquals(2, built)
        val repeated = draft(2 * angle, crossing)
        assertEquals(2, built)
        val cold = Body(holed.faces)
        val fresh = assertNotNull(DraftOutline(cold, top(cold), fit).across(target(2 * angle), true))
        assertEquals(fresh.faces.map { it.name }, repeated.faces.map { it.name })
        assertNear(fresh.properties.area, repeated.properties.area)
    }

    @Test
    fun theNearMarginAndTheWholeToleranceBelongToTheRegion() {
        val face = top(block)
        var built = 0
        fun draft(turn: Double, tolerance: Tolerance, near: Boolean) {
            val made = assertNotNull(DraftOutline(block, face, tolerance, near) { built++ }.across(target(turn), true))
            val added = side * side * (side / 2 - crossing) * tan(turn)
            assertNear(block.properties.volume + added, checkedProperties(made).volume)
        }
        draft(angle, fit, false)
        draft(2 * angle, fit, false)
        assertEquals(1, built)
        draft(angle, fit.copy(beside = fit.linear), false)
        assertEquals(2, built)
        draft(angle, fit, true)
        draft(2 * angle, fit, true)
        draft(angle, fit, true)
        assertEquals(4, built)
    }

    @Test
    fun aKeptFaceStillDependsOnTheExtentAndItsNeighbours() {
        val face = top(block)
        var built = 0
        fun draft(stock: Body) {
            val made = DraftOutline(stock, face, fit) { built++ }.across(target(angle), true)
            val added = side * side * (side / 2 - crossing) * tan(angle)
            assertNear(stock.properties.volume + added, assertNotNull(made).properties.volume)
        }
        draft(block)
        val far = box(1.0, 1.0, 1.0, Vec3.Y * (side * 2), "far")
        draft(carriedBody(block, emptyMap(), far.faces))
        val wall = block.facesBeside(face).first()
        val remade = Face(wall.surface, wall.forward, wall.loops, wall.name)
        draft(carriedBody(block, mapOf(wall to listOf(remade)), emptyList()))
        assertEquals(3, built)
    }

    @Test
    fun aDroppedRegionIsNeverPublished() {
        var wanted = true
        var built = 0
        val outline = DraftOutline(block, top(block), fit) {
            built++
            wanted = false
        }
        assertFailsWith<DroppedException> {
            whileStillWanted({ wanted }) { outline.across(target(angle), true) }
        }
        assertNotNull(outline.across(target(angle), true))
        assertEquals(2, built)
        assertFailsWith<DroppedException> {
            whileStillWanted({ false }) { outline.across(target(angle), true) }
        }
    }

    @Test
    fun distantBoxesAddNoRegionBuilds() {
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Y * (side + 2.0 * it), "far$it").faces }
            val stock = Body(holed.faces + others)
            var built = 0
            for (turn in listOf(angle, 2 * angle)) {
                val outline = DraftOutline(stock, top(holed), fit) { built++ }
                val made = assertNotNull(outline.across(target(turn), true))
                assertNear(expected(turn, crossing) + count, made.properties.volume)
            }
            built
        }
        assertEquals(listOf(2, 2), counts)
    }
}
