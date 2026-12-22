package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RimExtension
import dittocad.kernel.construct.RimOpening
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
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
import kotlin.test.assertTrue

class RimExtensionTest {
    private val fit = Tolerance.DEFAULT
    private val wall = Plane(Frame(Vec3.X * 4.0, Vec3.Y, Vec3.Z))
    private val profile = Profile.polygon(listOf(Vec2(4.0, 0.0), Vec2(6.0, 0.0), Vec2(6.0, 2.0), Vec2(4.0, 2.0)))
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val ring = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, PI, "ring").orThrow()
    private val opening = ring.faces.single { it.surface is Cylinder && !it.forward }
    private val stops = (0..2).map { Vertex(Vec3(4.0, 0.0, it.toDouble())) }

    private fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }

    private fun rail(a: Vertex, b: Vertex): Edge {
        val d = (b.position - a.position) / 3.0
        val points = listOf(a.position, a.position + d, b.position - d, b.position)
        val curve = BSplineCurve(3, List(4) { 0.0 } + List(4) { 1.0 }, points)
        return Edge(curve, 0.0, 1.0, a, b)
    }

    private val rises = stops.associateWith { v ->
        line(Vertex(v.position - Vec3.Y / 2.0), Vertex(v.position + Vec3.Y / 2.0))
    }

    private fun piece(strip: RimExtension, i: Int): List<Face> {
        val a = rises.getValue(stops[i])
        val b = rises.getValue(stops[i + 1])
        val top = rail(a.startVertex, b.startVertex)
        val bottom = rail(a.endVertex, b.endVertex)
        val rim = Coedge(line(stops[i], stops[i + 1]), false)
        val sides = assertNotNull(strip.sides(rim, top, bottom, i, rises::getValue))
        val back = Loop(listOf(Coedge(a, true), Coedge(bottom, true), Coedge(b, false), Coedge(top, false)))
        return sides + Face(wall, true, listOf(back), FaceName("back$i"))
    }

    @Test
    fun onlyTheOpeningOutlineIsReadForSplineWalls() {
        val rim = opening.edges.first { it.curve is Line }
        val flat = ring.facesOn(rim).single { it !== opening }
        val (a, b, c, d) = flat.loops.single().coedges.map { it.startVertex.position }
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val plane = BSplineSurface(1, 1, knots, knots, listOf(listOf(a, d), listOf(b, c)))
        val spline = Face(plane, true, flat.loops, flat.name)
        val faces = ring.faces.map { if (it === flat) spline else it }
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (it * 4.0), "box$it").faces }
            val model = Body(faces + others)
            var reads = 0
            val plan = RimOpening.of(opening) { edge ->
                reads++
                model.facesOn(edge)
            }
            assertEquals(mapOf(rim to spline), assertNotNull(plan).rims)
            assertEquals(opening.edges.size, reads)
        }
    }

    @Test
    fun twoWallPiecesShareOneSectionWithoutAnInternalCap() {
        val strip = RimExtension(opening, 1.0, fit)
        val faces = piece(strip, 0) + piece(strip, 1) + strip.ends
        val solid = Body(faces)
        assertEquals(2, strip.ends.size)
        assertTrue(BodyCheck.findings(solid, fit).isEmpty())
        assertNear(2.0, solid.properties.volume)
        assertNear(Vec3(3.0, -0.5, 0.0), solid.bounds.min)
    }

    @Test
    fun aWallCannotTurnBackIntoItsSlab() {
        val strip = RimExtension(opening, 1.0, fit)
        val a = rises.getValue(stops[0])
        val b = rises.getValue(stops[1])
        val rim = Coedge(line(stops[0], stops[1]), true)
        val high = rail(a.startVertex, b.startVertex)
        val low = rail(a.endVertex, b.endVertex)
        assertNull(strip.sides(rim, high, low, 0, rises::getValue))
        assertTrue(strip.ends.isEmpty())
    }

    @Test
    fun aStripWhoseFarEdgeStillHitsTheBoreIsNotUsed() {
        val strip = RimExtension(opening, 0.01, fit)
        val a = rises.getValue(stops[0])
        val b = rises.getValue(stops[1])
        val rim = Coedge(line(stops[0], stops[1]), false)
        val high = rail(a.startVertex, b.startVertex)
        val low = rail(a.endVertex, b.endVertex)
        assertNull(strip.sides(rim, high, low, 0, rises::getValue))
        assertTrue(strip.ends.isEmpty())
    }
}
