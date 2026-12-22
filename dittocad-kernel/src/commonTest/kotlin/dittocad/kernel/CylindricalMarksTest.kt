package dittocad.kernel

import dittocad.kernel.construct.CylinderTrim
import dittocad.kernel.construct.CylindricalMarks
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesMeeting
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CylindricalMarksTest {
    private val fit = Tolerance.DEFAULT
    private val radius = 5.0
    private val lift = 1.0
    private val width = 1.0
    private val middle = Vec3.Z * 4.0
    private val stock = Solids.cylinder(radius, middle.z * 2, "stock").orThrow()
    private val shaft = stock.faces.single { it.surface is Cylinder }
    private val top = Cylinder(Frame.WORLD, radius + lift)
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val picked = FaceName("mark")

    private inner class Ring(size: Double, inner: Boolean) {
        private val points = listOf(-Vec3.X, Vec3.Z, Vec3.X, -Vec3.Z).map { it * size }
        private val controls = points.mapIndexed { i, p ->
            val q = points[(i + 1) % points.size]
            listOf(middle + p, middle + p + q, middle + q)
        }

        private fun loop(cylinder: Cylinder): Loop {
            val trim = CylinderTrim(cylinder, Vec3.Y, fit.linear)
            val corners = points.map { Vertex(trim.point(middle + it)) }
            val uses = controls.mapIndexed { i, profile ->
                val curve = assertNotNull(trim.trim(BSplineCurve(2, knots, profile)))
                Coedge(Edge(curve, curve.from, curve.to, corners[i], corners[(i + 1) % points.size]), true)
            }
            return Loop(uses)
        }

        val low = loop(shaft.surface as Cylinder)
        val high = loop(top)
        private val rails = low.coedges.zip(high.coedges) { a, b ->
            val start = a.startVertex
            val end = b.startVertex
            val rise = end.position.distanceTo(start.position)
            Coedge(Edge(Line(start.position, Vec3.Y), 0.0, rise, start, end), true)
        }

        val walls = controls.mapIndexed { i, profile ->
            val row = profile.map { listOf(it, it + Vec3.Y * (radius * 2)) }
            val wall = BSplineSurface(2, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), row)
            val right = rails[(i + 1) % rails.size]
            val rim = Loop(listOf(low.coedges[i], right, high.coedges[i].reversed(), rails[i].reversed()))
            Face(wall, !inner, listOf(if (inner) rim.reversed() else rim), FaceName("side$size-$i"))
        }
    }

    private val outer = Ring(width, false)
    private val hole = Ring(width / 2, true)
    private val island = Face(shaft.surface, true, listOf(hole.low), FaceName("island"))
    private val cap = Face(top, true, listOf(outer.high, hole.high.reversed()), picked)
    private val support = Face(shaft.surface, true, shaft.loops + outer.low.reversed(), shaft.name)
    private val mark = Body(stock.faces - shaft + support + island + cap + outer.walls + hole.walls)

    @Test
    fun crossingTheSupportReversesOnlyTheWallsAndKeepsTheIsland() {
        val before = checkedProperties(mark).volume
        val after = Shells.moveFace(mark, picked, -2 * lift).orThrow()
        val moved = assertNotNull(after.faceCalled(picked))
        val floor = radius - lift
        assertEquals(floor, (moved.surface as Cylinder).radius)
        assertEquals(listOf(4, 4), moved.loops.map { it.coedges.size })
        assertSame(island, after.faceCalled(island.name))
        assertSame(support, after.faceCalled(support.name))
        (outer.walls + hole.walls).forEach { old ->
            val changed = assertNotNull(after.faceCalled(old.name))
            assertSame(old.surface, changed.surface)
            assertEquals(!old.forward, changed.forward)
        }
        // Each quadratic quadrant encloses five sixths of its control square.
        val projected = 4 * (5.0 / 6) * (width * width - width * width / 4)
        val least = projected * 2 * lift
        val most = least * floor / sqrt(floor * floor - width * width)
        assertTrue(before - checkedProperties(after).volume in least..most)
        assertNear(before, checkedProperties(Shells.moveFace(after, picked, 2 * lift).orThrow()).volume)
    }

    @Test
    fun onlyTheMarkAndItsSupportMeetTheSweep() {
        val visits = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "box$it").faces }
            val body = Body(mark.faces + far)
            var seen = 0
            val moved = CylindricalMarks(body, cap, fit) { bounds, margin ->
                body.facesMeeting(bounds, margin).also { seen += it.size }
            }.moved(-2 * lift)
            assertSame(far.last(), assertNotNull(moved).faceCalled(far.last().name))
            seen
        }
        assertTrue(visits.first() > 0)
        assertEquals(visits.first(), visits.last())
    }

    @Test
    fun aCollisionOrAZeroHeightNeedsADifferentConstruction() {
        val other = box(0.5, 0.5, 0.5, middle + Vec3.Y * (radius + lift * 2), "other")
        val body = Body(mark.faces + other.faces)
        assertNull(CylindricalMarks(body, cap, fit).moved(2 * lift))
        assertNull(CylindricalMarks(mark, cap, fit).moved(-lift))
        assertNull(CylindricalMarks(mark, cap, fit).moved(width - top.radius))
    }
}
