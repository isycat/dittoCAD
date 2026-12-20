package dittocad.kernel

import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.blend.StripProjection
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StripProjectionTest {
    private val tolerance = Tolerance.DEFAULT
    private val direction = (Vec3.X + Vec3.Y).normalized()
    private val across = Vec3.Z cross direction
    private val along = StripProjection(Vec3.ZERO, direction, tolerance)

    private fun block(from: Double, name: String): Body =
        Solids.box(Vec3(1.0, 1.0, 1.0), name, Frame(direction * from, direction, across), tolerance).orThrow()

    @Test
    fun twoTiltedBlocksAreSeparateEvenWhenTheirBoxesOverlapAlongTheCut() {
        val left = block(0.0, "left")
        val right = block(1.125, "right")
        val axis = direction / 2.0
        val edge = left.edges.single { it.midpoint.distanceTo(axis) <= tolerance.linear }
        val model = Body(left.faces + right.faces)
        val radius = 0.5
        val cut = assertNotNull(SectionCut.of(model, listOf(edge), Section.Round(radius), "round", tolerance))
        val made = cut.result()
        assertNear(2.0 - radius * radius * (1.0 - PI / 4.0), checkedProperties(made).volume)
        assertEquals(1, made.faces.count { it.surface is Cylinder })
        assertTrue(made.edges.any { it.midpoint.distanceTo(axis + direction * 1.125) <= tolerance.linear })
    }

    @Test
    fun twoSlotEndsLimitThePrismBeforeTheCut() {
        val stock = Solids.box(Vec3(5.0, 4.0, 4.0), "stock").orThrow()
        val at = Frame.WORLD.copy(origin = Vec3(1.0, -1.0, 2.0))
        val tool = Solids.box(Vec3(3.0, 3.0, 3.0), "slot", at).orThrow()
        val model = Booleans.subtract(stock, tool).orThrow()
        val edge = model.edges.single { it.midpoint.distanceTo(Vec3(2.5, 2.0, 4.0)) < tolerance.linear }
        val radius = 0.5
        val cut = assertNotNull(SectionCut.of(model, listOf(edge), Section.Round(radius), "round", tolerance))
        val made = cut.result()
        assertNear(68.0 - 3.0 * radius * radius * (1.0 - PI / 4.0), checkedProperties(made).volume)
        assertEquals(1, made.faces.count { it.surface is Cylinder })
    }

    private fun band(middle: Double): BSplineSurface {
        val u = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val radii = listOf(1.0, middle, 3.0)
        val points = radii.mapIndexed { i, r ->
            listOf(Vec3(r, 0.0, i.toDouble()), Vec3(2 * r, r, i.toDouble()), Vec3(0.0, r, i.toDouble()))
        }
        val weights = listOf(1.0, 0.75, 1.0).map { w -> listOf(w, w / 2, w) }
        return BSplineSurface(2, 2, u, u, points, weights)
    }

    @Test
    fun rationalRowsMustStayInOrderToBoundTheMiddleByTheRim() {
        val reach = StripProjection(Vec3.ZERO, Vec3.X, tolerance)
        assertNear(tolerance.linear, assertNotNull(reach.excess(band(2.5))))
        assertNull(reach.excess(band(4.0)))
    }

    @Test
    fun aLongerPieceRemainsAnObstacleBeyondTheShortPiecesInsideItsInterval() {
        val boxes = listOf(0.0 to 4.0, 1.0 to 2.0, 3.0 to 5.0)
        val seen = mutableSetOf<Int>()
        val spans = along.spaces(boxes, boxes.indices.toList(), setOf(2)) { index ->
            seen += index
            boxes[index]
        }
        assertEquals(setOf(0, 2), seen)
        assertTrue(spans.getValue(2).before < 0.0)
    }

    @Test
    fun afterProjectionAnUnchangedPieceCanBeNearestOnEitherSide() {
        val boxes = listOf(0.0 to 4.0, 1.0 to 2.5, 3.0 to 5.0, 5.25 to 5.75, 4.0 to 9.0)
        val seen = mutableSetOf<Int>()
        val spans = along.spaces(boxes, boxes.indices.toList(), setOf(2)) { index ->
            seen += index
            when (index) {
                0 -> 0.0 to 1.0
                4 -> 6.0 to 9.0
                else -> boxes[index]
            }
        }
        assertEquals(setOf(0, 2, 4), seen)
        assertNear(0.25, spans.getValue(2).before)
        assertNear(0.125, spans.getValue(2).after)
    }

    @Test
    fun unrelatedOverlappingBoxesNeedNoExactProjection() {
        val pair = listOf(block(0.0, "left"), block(1.125, "right"))
        val near = pair.map { -it.bounds.reachAlong(Vec3.ZERO, -direction) to it.bounds.reachAlong(Vec3.ZERO, direction) }
        fun checks(count: Int): Int {
            val boxes = near + List(count) { 10.0 to 11.0 }
            var calls = 0
            val spans = along.spaces(boxes, boxes.indices.toList(), setOf(0)) {
                calls++
                along.of(pair[it])
            }
            assertNear(0.0625, spans.getValue(0).after)
            return calls
        }
        assertEquals(2, checks(10))
        assertEquals(2, checks(1000))
    }
}
