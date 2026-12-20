package dittocad.kernel

import dittocad.kernel.construct.CrossedRidges
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CrossedRidgesTest {
    private fun blank(): Body {
        val start = Vec2(RADIUS, 0.0)
        val sides = listOf(
            Segment.ArcTo(Vec2(0.0, RADIUS), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(-1.0, RADIUS)),
            Segment.LineTo(Vec2(-1.0, -1.0)),
            Segment.LineTo(Vec2(RADIUS, -1.0)),
            Segment.LineTo(start),
        )
        val profile = Profile(ProfileLoop.Path(start, sides))
        val bar = Solids.extrude(profile, Frame.WORLD, HEIGHT, "bar").orThrow()
        val tip = bar.faces.single { it.surface is Cylinder }
        val sidesOfTip = tip.edges.filter { it.curve is Line }.map { edge -> bar.facesOn(edge).single { it !== tip } }
        return Body(bar.faces.flatMap { if (it in sidesOfTip) ridge(it, tip) else listOf(it) })
    }

    private fun ridge(wall: Face, tip: Face): List<Face> {
        val uses = wall.loops.single().coedges
        val i = uses.indexOfFirst { it.edge.midpoint.z == 0.0 }
        val (base, right, cap, left) = uses.drop(i) + uses.take(i)
        val corner = if (left.edge in tip.edges) base.startVertex else base.endVertex
        val peak = corner.position + wall.normalAt(base.edge.midpoint) * RUN
        val lower = Vertex(peak + Vec3.Z * 0.5)
        val upper = Vertex(peak + Vec3.Z * (HEIGHT - 0.5))
        val axis = join(lower, upper)
        val a = join(base.startVertex, lower)
        val b = join(lower, base.endVertex)
        val c = join(cap.startVertex, upper)
        val d = join(upper, cap.endVertex)
        val loops = listOf(
            listOf(a, axis, d, left),
            listOf(b, right, c, axis.reversed()),
            listOf(base, b.reversed(), a.reversed()),
            listOf(cap, d.reversed(), c.reversed()),
        )
        return loops.mapIndexed { index, loop ->
            val start = loop[0].startVertex.position
            val along = loop[0].endVertex.position - start
            val side = loop[1].endVertex.position - start
            val sheet = Plane(Frame.fromZ(start, (along cross side).normalized()))
            Face(sheet, true, listOf(Loop(loop)), FaceName("${wall.name}.ridge$index"))
        }
    }

    private fun join(a: Vertex, b: Vertex): Coedge {
        val d = b.position - a.position
        return Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
    }

    @Test
    fun theRaisedStripAndItsTwoWallsRecoverTheirShapesWithoutAHistory() {
        val original = blank()
        val tip = original.faces.single { it.surface is Cylinder }
        val lifted = Shells.moveFace(original, tip.name, TRAVEL).orThrow()
        val expected = HEIGHT * PI * TRAVEL * (2 * RADIUS + TRAVEL) / 4
        val before = checkedProperties(original).volume
        assertNear(expected, checkedProperties(lifted).volume - before)
        val loose = Body(lifted.faces.map { Face(it.surface, it.forward, it.loops, it.name) })
        val restored = Shells.moveFace(loose, tip.name, -TRAVEL).orThrow()
        assertNear(before, checkedProperties(restored).volume)
        assertEquals(original.faces.size, restored.faces.size)
        original.faces.forEach { first ->
            val last = assertNotNull(restored.faceCalled(first.name))
            assertEquals(first.surface, last.surface)
            assertEquals(first.forward, last.forward)
            assertEquals(first.edges.size, last.edges.size)
            assertTrue(first.edges.all { e -> last.edges.any { q -> e.midpoint.distanceTo(q.midpoint) <= Tolerance.DEFAULT.linear } })
        }
        assertNull(CrossedRidges(original, Tolerance.DEFAULT).moved(tip.name, RUN / 2))
    }

    @Test
    fun unrelatedBoxesAddNoEdgeVisits() {
        val bar = blank()
        val tip = bar.faces.single { it.surface is Cylinder }
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(bar.faces + others)
            var seen = 0
            val change = CrossedRidges(model, Tolerance.DEFAULT) {
                seen++
                model.facesOn(it)
            }
            val made = assertNotNull(change.moved(tip.name, TRAVEL))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }

    private companion object {
        const val RADIUS = 2.0
        const val HEIGHT = 4.0
        const val RUN = 1.0
        const val TRAVEL = 1.5
    }
}
