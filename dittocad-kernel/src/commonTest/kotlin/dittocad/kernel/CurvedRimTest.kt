package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.curvedRim
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CurvedRimTest {
    private val radius = 0.5
    private val height = 0.1
    private val a = 0.25
    private val fit = Tolerance.DEFAULT
    private val top = FaceName("rib.top")

    private fun block(): Body {
        val frame = Frame.WORLD.copy(origin = Vec3(-3.0, -3.0, -1.0))
        val stock = Solids.box(Vec3(6.0, 6.0, 1.0), "block", frame).orThrow()
        val p = Vec2(-1.0, 0.0)
        val q = Vec2(1.0, 0.0)
        val mid = Vec2(0.0, -a)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val left = BSplineCurve(2, knots, listOf(-Vec3.X, Vec3(-0.5, -a, 0.0), -Vec3.Y * a))
        val right = BSplineCurve(2, knots, listOf(-Vec3.Y * a, Vec3(0.5, -a, 0.0), Vec3.X))
        val path = listOf(
            Segment.CurveTo(mid, left),
            Segment.CurveTo(q, right),
            Segment.LineTo(Vec2(1.0, 1.0)),
            Segment.LineTo(Vec2(-1.0, 1.0)),
            Segment.LineTo(p),
        )
        val rib = Solids.extrude(Profile(ProfileLoop.Path(p, path)), Frame.WORLD, height, "rib").orThrow()
        val upper = assertNotNull(stock.faceNamed(FaceName("block.top")))
        val lower = assertNotNull(rib.faceNamed(FaceName("rib.bottom")))
        val base = upper.withLoops(upper.loops + lower.loops.first())
        return Body((stock.faces - upper) + (rib.faces - lower) + base)
    }

    private fun removed(): Double {
        val slope = 2.0 * a
        val length = sqrt(1.0 + slope * slope) + asinh(slope) / slope
        val turn = 2.0 * atan(slope)
        val reach = sqrt(height * (2 * radius - height))
        val low = radius - height
        val section = radius * reach - (low * reach + radius * radius * asin(reach / radius)) / 2.0
        val first = reach * section - radius * reach * reach / 2.0 + (radius * radius * radius - low * low * low) / 3.0
        return section * length - first * turn
    }

    @Test
    fun aSharedPostLeavesNoCapAcrossTheMiddleOfTheRound() {
        val body = block()
        val edges = assertNotNull(body.faceNamed(top)).edges.filter { it.curve is BSplineCurve }
        val before = checkedProperties(body).volume
        assertEquals(2, edges.size)
        val tool = assertNotNull(curvedRim(body, edges.reversed(), radius, "round", fit))
        val cut = assertNotNull(tool.subtract(body, fit))
        val made = Blends.filletMade(body, edges, radius, "round").orThrow()
        val chained = Blends.filletMade(body, listOf(edges.first()), radius, "round", chain = true).orThrow()
        for (result in listOf(cut, made, chained)) {
            assertNear(removed(), before - checkedProperties(result).volume)
        }
        val one = Blends.filletMade(body, listOf(edges.first()), radius, "round").orThrow()
        assertNear(removed() / 2.0, before - checkedProperties(one).volume)
        assertNull(curvedRim(body, edges, height, "round", fit))
    }

    @Test
    fun onlySelectedWallsSupplyTheCutter() {
        val rib = block()
        val edges = assertNotNull(rib.faceNamed(top)).edges.filter { it.curve is BSplineCurve }
        for (count in listOf(10, 1000)) {
            val distant = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val body = Body(rib.faces + distant)
            val cutter = assertNotNull(curvedRim(body, edges, radius, "round", fit))
            val tool = cutter.tool
            var seen = 0
            val cut = cutter.subtract(body, fit) { bounds ->
                body.facesMeeting(bounds, fit.linear).also { seen += it.size }
            }
            assertNotNull(cut)
            assertEquals(rib.facesMeeting(tool.bounds, fit.linear).size, seen)
            assertEquals(7, tool.faces.size)
            for (edge in edges) {
                val pair = body.facesOn(edge).map { it.name.value }.sorted().joinToString("|")
                assertNotNull(tool.faceOfName(FaceName("round[$pair]")))
            }
        }
    }
}
