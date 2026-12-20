package dittocad.kernel

import dittocad.kernel.blend.CurvedRoot
import dittocad.kernel.check.area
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
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ShortRoundTest {
    private val radius = 0.5
    private val height = 0.1
    private val tolerance = Tolerance.DEFAULT

    private fun narrow(gap: Double): Pair<Body, Edge> {
        val x = 0.125
        val bend = 2.0
        fun profile(half: Double, lift: Double, top: Double): ProfileLoop {
            val low = bend * (half * half - x * x) + lift
            val p = Vec2(-half, low)
            val q = Vec2(half, low)
            val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
            val middle = low - 2.0 * bend * half * half
            val controls = listOf(Vec3(-half, low, 0.0), Vec3(0.0, middle, 0.0), Vec3(half, low, 0.0))
            val curve = BSplineCurve(2, knots, controls)
            val path = listOf(
                Segment.CurveTo(q, curve),
                Segment.LineTo(Vec2(half, top)),
                Segment.LineTo(Vec2(-half, top)),
                Segment.LineTo(p),
            )
            return ProfileLoop.Path(p, path)
        }
        val outer = profile(x, 0.0, 1.0)
        val inner = profile(0.1, gap, 0.75)
        val frame = Frame.WORLD.copy(origin = Vec3(-3.0, -3.0, -1.0))
        val block = Solids.box(Vec3(6.0, 6.0, 1.0), "block", frame).orThrow()
        val rib = Solids.extrude(Profile(outer, listOf(inner)), Frame.WORLD, height, "rib").orThrow()
        val upper = checkNotNull(block.faceCalled(FaceName("block.top")))
        val lower = checkNotNull(rib.faceCalled(FaceName("rib.bottom")))
        val base = upper.withLoops(upper.loops + lower.loops.first())
        val floors = lower.loops.drop(1).map { Face(upper.surface, upper.forward, listOf(it), FaceName("island")) }
        val body = Body((block.faces - upper) + (rib.faces - lower) + base + floors)
        val top = checkNotNull(body.faceCalled(FaceName("rib.top")))
        val edge = top.loops.first().coedges.single { it.edge.curve is BSplineCurve }.edge
        return body to edge
    }

    @Test
    fun aRoundStopsBeforeItsNormalLinesCross() {
        val (body, edge) = narrow(0.15)
        val before = checkedProperties(body).volume
        val made = assertNotNull(CurvedRoot(body, edge, radius, tolerance).made("fillet"))
        val patch = made.facesAnswering(FaceName("fillet[rib.side0|rib.top]")).single()
        assertNear(0.032208299390594, patch.area())
        assertNear(0.001727999257959, before - checkedProperties(made).volume)
        val (wide, rim) = narrow(0.25)
        assertNull(CurvedRoot(wide, rim, radius, tolerance).made("fillet"))
    }

    @Test
    fun onlyWallsInTheShortRoundCanReachItsClosingEdge() {
        val (body, edge) = narrow(0.15)
        fun checks(count: Int): Int {
            val others = (1..count).flatMap {
                val frame = Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$it", frame).orThrow().faces
            }
            val model = Body(body.faces + others)
            var seen = 0
            val change = CurvedRoot(model, edge, radius, tolerance) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.made("fillet"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
