package dittocad.kernel

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.onlyOnRails
import dittocad.kernel.geometry.ChordSide
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RimRailContactTest {
    private val slant = PI / 12
    private val top = Plane(Frame(Vec3.ZERO, Vec3(cos(slant), 0.0, sin(slant)), Vec3.Y))

    private fun strip(
        radius: Double,
        into: Double,
        down: Double,
        lifted: Boolean,
        distance: Double = 0.99,
        span: ClosedFloatingPointRange<Double> = 0.0..PI / 2,
    ): Face {
        val wall = Cylinder(Frame.WORLD, radius)
        val section = intersect(top, wall, Tolerance.DEFAULT) as SurfaceIntersection.Curves
        val edge = section.curves.single() as Ellipse
        val rail = NormalFoot(edge, top, distance, into)
        val cut = NormalFoot(edge, wall, distance, down)
        val other = if (lifted) ChordSide(rail, cut, edge, poleInside = false, lift = 1.0, over = span) else cut
        val side = Ruled(rail, other, span)
        fun along(curve: Curve) = Edge(
            curve,
            span.start,
            span.endInclusive,
            Vertex(curve.point(span.start)),
            Vertex(curve.point(span.endInclusive)),
        )
        fun end(from: Vertex, to: Vertex): Coedge {
            val way = to.position - from.position
            return Coedge(Edge(Line(from.position, way.normalized()), 0.0, way.length, from, to), true)
        }
        val a = along(rail)
        val b = along(other)
        val rim = Loop(listOf(Coedge(a, true), end(a.endVertex, b.endVertex), Coedge(b, false), end(b.startVertex, a.startVertex)))
        return Face(side, true, listOf(rim), FaceName(if (lifted) "cutter" else "bevel"))
    }

    @Test
    fun onlyOppositeSidesOfThePlaneRuleOutAnInteriorLoop() {
        val bevel = strip(12.0, 1.0, -1.0, lifted = false)
        val cutter = strip(10.0, -1.0, -1.0, lifted = true)
        assertTrue(onlyOnRails(bevel, cutter))
        assertTrue(onlyOnRails(cutter, bevel))
        assertFalse(onlyOnRails(bevel, strip(10.0, -1.0, 1.0, lifted = true)))
        assertFalse(onlyOnRails(bevel, strip(10.0, -1.0, -1.0, lifted = true, distance = 20.0)))
    }

    @Test
    fun aWholeTurnOrARailBeyondItsStripNeedsTheFullCheck() {
        val bevel = strip(12.0, 1.0, -1.0, lifted = false)
        val whole = strip(10.0, -1.0, -1.0, lifted = true, span = 0.0..2 * PI)
        assertFalse(onlyOnRails(bevel, whole))
        val cutter = strip(10.0, -1.0, -1.0, lifted = true)
        val short = (cutter.surface as Ruled).copy(within = 0.0..PI / 4)
        assertFalse(onlyOnRails(bevel, Face(short, cutter.forward, cutter.loops, cutter.name)))
    }

    @Test
    fun anInwardOffsetPastItsFirstCuspCannotRuleOutALoop() {
        val bevel = strip(12.0, 1.0, -1.0, lifted = false, distance = 12.0)
        val cutter = strip(10.0, -1.0, -1.0, lifted = true)
        assertFalse(onlyOnRails(bevel, cutter))
    }

    @Test
    fun aShallowCrossingStillSplitsBothRailsAtTheSamePoint() {
        val bevel = strip(12.0, 1.0, -1.0, lifted = false, distance = 1.01)
        val cutter = strip(10.0, -1.0, -1.0, lifted = true, distance = 1.01)
        val before = TracingWork.followedMeetings
        val cells = TracingWork.cells
        val patches = TracingWork.patches
        val cuts = Arrangement(Body(listOf(bevel)), Body(listOf(cutter)), Tolerance.DEFAULT)
        fun vertices(face: Face) = cuts.split(face).single().edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        val point = vertices(bevel).intersect(vertices(cutter)).single().position
        assertTrue(abs(top.signedDistance(point)) <= Tolerance.DEFAULT.linear)
        assertTrue(TracingWork.followedMeetings > before)
        assertEquals(0L, TracingWork.patches - patches)
        assertEquals(0L, TracingWork.cells - cells)
    }

    @Test
    fun theCutterClearOfTheBevelNeedsNoPatchSearch() {
        val small = work(10)
        assertTrue(small > 0)
        assertEquals(small, work(1_000))
    }

    private fun work(count: Int): Long {
        val bevel = strip(12.0, 1.0, -1.0, lifted = false)
        val cutter = strip(10.0, -1.0, -1.0, lifted = true)
        val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (30.0 + 2.0 * it), "far$it").faces }
        val stock = Body(listOf(bevel) + others)
        val tool = Body(listOf(cutter))
        val before = TracingWork.followedMeetings
        val patches = TracingWork.patches
        val cells = TracingWork.cells
        val cuts = Arrangement(stock, tool, Tolerance.DEFAULT)
        assertEquals(1, cuts.split(bevel).size)
        assertEquals(1, cuts.split(cutter).size)
        assertEquals(0L, TracingWork.patches - patches)
        assertEquals(0L, TracingWork.cells - cells)
        return TracingWork.followedMeetings - before
    }
}
