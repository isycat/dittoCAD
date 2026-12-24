package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BoreBevel
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.straightEdge
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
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
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BoreBevelTest {
    private val axes = listOf(Vec3.X, Vec3.Y, -Vec3.X, -Vec3.Y)
    private val linear = listOf(0.0, 0.0, 1.0, 1.0)
    private val quadratic = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val weights = listOf(1.0, sqrt(0.5), 1.0)

    private fun next(i: Int) = (i + 1) % axes.size

    private fun quarters(center: Vec3, radius: Double): List<Edge> {
        val vertices = axes.map { Vertex(center + it * radius) }
        return axes.indices.map { i ->
            val a = axes[i]
            val b = axes[next(i)]
            val points = listOf(a, a + b, b).map { center + it * radius }
            Edge(BSplineCurve(2, quadratic, points, weights), 0.0, 1.0, vertices[i], vertices[next(i)])
        }
    }

    private fun ring(frame: Frame, radius: Double): Loop {
        val vertex = Vertex(frame.origin + frame.x * radius)
        val edge = Edge(Circle(frame, radius), 0.0, TWO_PI, vertex, vertex)
        return Loop(listOf(Coedge(edge, true)))
    }

    private fun eccentric(shift: Double = 0.25): Body {
        val bore = Frame.WORLD.copy(origin = Vec3.X * shift)
        val lip = Frame.WORLD.copy(origin = Vec3.Z * 5.0)
        val low = quarters(bore.origin + Vec3.Z * 4.0, 4.0)
        val high = quarters(lip.origin, 5.0)
        val ends = axes.indices.map { straightEdge(low[it].startVertex, high[it].startVertex) }
        val bands = axes.indices.map { i ->
            val rows = listOf(low[i], high[i]).map { (it.curve as BSplineCurve).points }
            val patch = BSplineSurface(1, 2, linear, quadratic, rows, listOf(weights, weights))
            val up = Coedge(ends[i], true)
            val down = Coedge(ends[next(i)], false)
            val loop = Loop(listOf(up, Coedge(high[i], true), down, Coedge(low[i], false)))
            Face(patch, true, listOf(loop), FaceName("bevel$i"))
        }
        val floor = ring(Frame.WORLD, 9.0)
        val bottom = ring(bore, 4.0)
        val rim = ring(Frame.WORLD.copy(origin = Vec3.Z * 6.0), 9.0)
        val foot = Loop(low.map { Coedge(it, true) })
        val mouth = Loop(high.map { Coedge(it, true) })
        val walls = listOf(
            Face(Plane(Frame.WORLD), false, listOf(floor.reversed(), bottom), FaceName("floor")),
            Face(Cylinder(Frame.WORLD, 9.0), true, listOf(floor, rim.reversed()), FaceName("outer")),
            Face(Cylinder(bore, 4.0), false, listOf(bottom.reversed(), foot), FaceName("bore")),
            Face(Cone(lip, 5.0, 4.0), false, listOf(mouth.reversed(), rim), FaceName("cap")),
        )
        return Body(bands + walls)
    }

    @Test
    fun anEccentricBevelFindsItsWallAcrossOnlyTheTwoCurvedRails() {
        val stock = eccentric()
        val pick = assertNotNull(stock.faceCalled(FaceName("bevel0")))
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "other$it").faces }
            val group = Body(stock.faces + others)
            var seen = 0
            val bevel = BoreBevel.of(pick) { edge ->
                seen++
                group.facesOn(edge)
            }
            assertNotNull(bevel)
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }

    @Test
    fun onlyAContinuousBoreEndingOnTheOffsetConeCanCloseTheBevel() {
        val stock = eccentric(0.0)
        val pick = assertNotNull(stock.faceCalled(FaceName("bevel0")))
        val bevel = assertNotNull(BoreBevel.of(pick, stock::facesOn))
        val wall = 0.5
        val base = 5.0 - (5.0 + wall * sqrt(17.0)) / 4
        val outer = 8.0
        val inner = 4.0 + wall
        val profile = Profile.polygon(
            listOf(Vec2(2.0, 1.0), Vec2(outer, 1.0), Vec2(outer, base + outer / 4), Vec2(2.0, base + 0.5)),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val core = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, TWO_PI, "core").orThrow()
        fun trim(height: Double) = bevel.trimmed(core, wall, Tolerance.DEFAULT) { tube ->
            Solids.cylinder(tube.radius + wall, height, "wall", tube.frame).orThrow()
        }
        assertNull(trim(3.0))
        val cut = assertNotNull(trim(6.0))
        val straight = (base - 1.0) * (outer * outer - inner * inner)
        val taper = (outer * outer * outer - inner * inner * inner) / 6
        assertNear(PI * (straight + taper), checkedProperties(cut).volume)
    }

    @Test
    fun anOutwardCylinderIsNotABore() {
        val void = eccentric().faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) }
        val block = box(20.0, 20.0, 8.0, Vec3(-10.0, -10.0, -1.0), "block")
        val stock = Body(block.faces + void)
        val pick = assertNotNull(stock.faceCalled(FaceName("bevel0")))
        assertNull(BoreBevel.of(pick, stock::facesOn))
    }
}
