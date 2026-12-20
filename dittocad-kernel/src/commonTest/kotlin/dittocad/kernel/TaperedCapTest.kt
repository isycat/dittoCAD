package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TaperedCapTest {
    private val height = 2.0
    private val length = 4.0
    private val narrow = 0.25
    private val slope = 0.5
    private val distance = 0.5
    private val tolerance = Tolerance.DEFAULT
    private val stock = wedge()

    @Test
    fun chamferContinuesOntoTheSlopeBeyondTheShortEdge() {
        val (body, edge) = stock
        val made = Blends.chamfer(body, listOf(edge), distance, "bevel").orThrow()
        val x = distance - narrow
        // The narrow end clips a tetrahedron from the triangular prism the chamfer removes.
        val expected = length * distance * distance / 2.0 - x * x * x / (6.0 * slope)
        assertEquals(expected, checkedProperties(body).volume - checkedProperties(made).volume, tolerance.linear)
        val bevel = made.faces.single { it.surface is Ruled }
        assertEquals(5, bevel.edges.size)
        assertTrue(bevel.edges.all { it.endGap <= tolerance.linear })
        assertSame(body.answers, made.descent?.from)
    }

    @Test
    fun aSmallerChamferEndsEntirelyOnTheEndWall() {
        val (body, edge) = stock
        val d = narrow / 2
        val made = Blends.chamfer(body, listOf(edge), d, "bevel").orThrow()
        assertEquals(length * d * d / 2.0, checkedProperties(body).volume - checkedProperties(made).volume, tolerance.linear)
        assertEquals(4, made.faces.single { it.surface is Ruled }.edges.size)
    }

    @Test
    fun continuingTheCutVisitsOnlyTheSameCorners() {
        fun turns(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(20.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(stock.first.faces + others.flatMap { it.faces })
            val before = BlendWork.turns
            val made = Blends.chamfer(group, listOf(stock.second), distance, "bevel").orThrow()
            val distant = others.last().faces.last()
            assertSame(distant, made.faceCalled(distant.name))
            return BlendWork.turns - before
        }
        val count = turns(10)
        assertTrue(count > 0)
        assertEquals(count, turns(1000))
    }

    private fun wedge(): Pair<Body, Edge> {
        val outline = listOf(Vec2(0.0, 0.0), Vec2(length, 0.0), Vec2(length, narrow + length * slope), Vec2(0.0, narrow))
        val body = Solids.extrude(Profile.polygon(outline), Frame.WORLD, height, "taper").orThrow()
        val old = body.edges.single { it.midpoint.distanceTo(Vec3.X * (length / 2)) <= tolerance.linear }
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val curve = BSplineCurve(1, knots, listOf(old.startVertex.position, old.endVertex.position))
        val edge = Edge(curve, 0.0, 1.0, old.startVertex, old.endVertex)
        val net = listOf(Vec3.ZERO, Vec3.X * length).map { listOf(it, it + Vec3.Z * height) }
        val wall = BSplineSurface(1, 1, knots, knots, net)
        val updated = body.facesOn(old).associateWith { face ->
            val loops = face.loops.map { loop ->
                Loop(loop.coedges.map { if (it.edge === old) Coedge(edge, it.forward) else it })
            }
            val side = (face.normalAt(old.midpoint) dot Vec3.Y) < 0.0
            listOf(if (side) Face(wall, true, loops, face.name, face.origins) else face.withLoops(loops))
        }
        val wedge = carriedBody(body, updated, emptyList())
        return wedge to edge
    }
}
