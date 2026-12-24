package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.CoveredRound
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CoveredRoundTest {
    private val radius = 0.3
    private val wall = 0.5
    private val fit = Tolerance.DEFAULT
    private val start = Vec2(2.0, 0.0)
    private val profile = Profile(
        ProfileLoop.Path(
            start,
            listOf(
                Segment.LineTo(Vec2(6.0, 0.0)),
                Segment.LineTo(Vec2(6.0, 4.0 - radius)),
                Segment.ArcTo(Vec2(6.0 - radius, 4.0), Vec2(6.0 - radius, 4.0 - radius), true),
                Segment.LineTo(Vec2(2.0, 4.0)),
                Segment.LineTo(start),
            ),
        ),
    )
    private val straight = Solids.extrude(profile, Frame.WORLD, 5.0, "bar").orThrow()
    private val corner = straight.faces.single { it.surface is Cylinder }

    @Test
    fun bothStraightAndBentRoundsAreCoveredByTheirNeighbours() {
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val bent = Solids.revolve(profile, Frame.WORLD, axis, PI / 2.0, "bend").orThrow()
        for ((body, pick) in listOf(straight to corner, bent to bent.faces.single { it.surface is Torus })) {
            val result = checkClosed(body, pick)
            if (body === straight) assertNear(36.0, checkedProperties(body).volume - checkedProperties(result).volume)
            assertFalse(CoveredRound(radius / 2, fit, body::facesOn).covers(pick))
        }
    }

    @Test
    fun aCoveredRoundKeepsTheWholePlateWhenItsCapsLeaveNoRoom() {
        val plate = Solids.extrude(profile, Frame.WORLD, radius * 2, "plate").orThrow()
        val round = plate.faces.single { it.surface is Cylinder }
        assertTrue(CoveredRound(wall, fit, plate::facesOn).covers(round))
        val shell = Shells.shell(plate, wall, setOf(round.name), "shell", fit).orThrow()
        assertTrue(shell === plate)
        assertNear(checkedProperties(plate).volume, checkedProperties(shell).volume)
    }

    private fun checkClosed(body: Body, pick: Face): Body {
        val result = Shells.shell(body, wall, setOf(pick.name), "shell", fit).orThrow()
        val closed = Shells.shell(body, wall, emptySet(), "shell", fit).orThrow()
        assertEquals(2, result.shells.size)
        assertNotNull(result.faceCalled(pick.name))
        assertNear(checkedProperties(closed).volume, checkedProperties(result).volume)
        assertTrue(checkedProperties(result).volume < checkedProperties(body).volume)
        return result
    }

    @Test
    fun aRoundWithSplineEndsLiesWithinTheBoreWall() {
        val axis = Axis2(Vec2(8.0, 0.0), Vec2(0.0, 1.0))
        val ring = Solids.revolve(profile, Frame.WORLD, axis, PI / 2.0, "ring").orThrow()
        val round = ring.faces.single { it.surface is Torus }
        val ends = round.edges.mapNotNull { edge -> asSpline(edge)?.let { edge to it } }.toMap()
        assertEquals(2, ends.size)
        val body = Body(
            ring.faces.map { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { it.copy(edge = ends[it.edge] ?: it.edge) }) }
                Face(face.surface, face.forward, loops, face.name)
            },
        )
        val pick = body.faces.single { it.surface is Torus }
        assertTrue(CoveredRound(wall, fit, body::facesOn).covers(pick))
        assertFalse(CoveredRound(radius / 2, fit, body::facesOn).covers(pick))
    }

    @Test
    fun aTipBetweenTwoConvergingFlanksNeedsRoomForBothWalls() {
        val base = Vec2(2.375, 0.0)
        val path = ProfileLoop.Path(
            base,
            listOf(
                Segment.ArcTo(Vec2(0.375, 4.0), Vec2(-2.625, 0.0), true),
                Segment.ArcTo(Vec2(-0.375, 4.0), Vec2(0.0, 0.0), true),
                Segment.ArcTo(Vec2(-2.375, 0.0), Vec2(2.625, 0.0), true),
                Segment.LineTo(base),
            ),
        )
        val tooth = Solids.extrude(Profile(path), Frame.WORLD, 5.0, "tooth").orThrow()
        val tip = tooth.faces.filter { it.surface is Cylinder }.minBy { (it.surface as Cylinder).radius }
        checkClosed(tooth, tip)
        assertFalse(CoveredRound(0.125, fit, tooth::facesOn).covers(tip))
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val group = Body(tooth.faces + others)
            var seen = 0
            val covered = CoveredRound(wall, fit) { group.facesOn(it).also { seen++ } }
            assertTrue(covered.covers(tip))
            assertEquals(2, seen)
        }
    }

    @Test
    fun aNarrowArcAloneDoesNotProveTheFlanksConverge() {
        val base = Vec2(0.375, 0.0)
        val path = ProfileLoop.Path(
            base,
            listOf(
                Segment.LineTo(Vec2(0.375, 4.0)),
                Segment.ArcTo(Vec2(-0.375, 4.0), Vec2(0.0, 0.0), true),
                Segment.LineTo(Vec2(-0.375, 0.0)),
                Segment.LineTo(base),
            ),
        )
        val bar = Solids.extrude(Profile(path), Frame.WORLD, 5.0, "bar").orThrow()
        val tip = bar.faces.single { it.surface is Cylinder }
        assertFalse(CoveredRound(wall, fit, bar::facesOn).covers(tip))
    }

    private fun asSpline(edge: Edge): Edge? {
        val arc = edge.curve as? Circle ?: return null
        if (abs(arc.radius - radius) > fit.linear) return null
        val from = edge.startVertex
        val to = edge.endVertex
        val corner = from.position + to.position - arc.frame.origin
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val spline = BSplineCurve(2, knots, listOf(from.position, corner, to.position), listOf(1.0, sqrt(0.5), 1.0))
        return Edge(spline, 0.0, 1.0, from, to)
    }

    @Test
    fun theTwoContactsDecideCoverageWithoutVisitingOtherSolids() {
        for (size in listOf(10, 1000)) {
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").faces }
            val group = Body(straight.faces + others)
            var seen = 0
            val covered = CoveredRound(wall, fit) { group.facesOn(it).also { seen++ } }
            assertTrue(covered.covers(corner))
            assertEquals(2, seen)
        }
    }
}
