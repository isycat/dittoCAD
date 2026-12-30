package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.FilletRefit
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.stoppedFlat
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.withEdges
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val TRACK = 6.0
private const val GROOVE = 1.28355
private const val BALL = 1.284
private const val FILLET = 0.5

/** The volumes were summed over a grid of the space between ball, race and rolled ball, 0.004 a side. */
private const val GRID = 5e-4
private const val OUTER_FILL = 0.4360

/** Two ways of making one fillet agree to a millionth of a cubic millimetre. */
private const val SAME = 1e-6

/**
 * A ball just larger than the groove of the race it sits in: along the edge where they meet the gap opens by under two
 * degrees, and a ball that fits it rests far from the edge, where the tangent planes there do not lead.
 */
class BallRaceEdgeFilletTest {
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    /** The race inside the track or, with [side] 1, outside it, its groove as deep as a millimetre off the track. */
    private fun race(side: Double): Body {
        val (rim, far) = TRACK + side to TRACK + side * 2
        val depth = sqrt(GROOVE * GROOVE - 1.0)
        val start = Vec2(rim, -2.0)
        val parts = listOf(
            Segment.LineTo(Vec2(rim, -depth)),
            Segment.ArcTo(Vec2(rim, depth), Vec2(TRACK, 0.0), side > 0),
            Segment.LineTo(Vec2(rim, 2.0)),
            Segment.LineTo(Vec2(far, 2.0)),
            Segment.LineTo(Vec2(far, -2.0)),
            Segment.LineTo(start),
        )
        val profile = Profile(ProfileLoop.Path(start, parts))
        val ring = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2.0 * PI, "race").orThrow()
        val ball = Face(Sphere(Frame(Vec3.Y * TRACK, Vec3.X, Vec3.Y), BALL), true, emptyList(), FaceName("ball"))
        return Booleans.union(ring, Body(listOf(ball))).orThrow()
    }

    private inline fun <reified S : Surface> Body.ballEdges(): List<Edge> =
        edges.filter { edge -> facesOn(edge).let { on -> on.any { it.surface is Sphere } && on.any { it.surface is S } } }

    private fun Body.filleted(edge: Edge): Pair<Body, Double> {
        val made = Blends.fillet(this, listOf(edge), FILLET, "round").orThrow()
        return made to checkedProperties(made).volume - checkedProperties(this).volume
    }

    private fun Body.flatEnds(before: Body) = faces.filter { face -> face.surface is Plane && before.faceNamed(face.name) == null }

    @Test
    fun theFilletInTheGrooveReachesTheBallAndEndsFlatWhereItsEdgeEnds() {
        val body = race(-1.0)
        val picked = body.ballEdges<Torus>()
        assertEquals(2, picked.size)
        picked.forEach { edge ->
            val (made, filled) = body.filleted(edge)
            assertNear(0.2999, filled, GRID)
            val round = made.faces.single { it.surface is Pipe }
            assertTrue(round.edges.any { side -> made.facesOn(side).any { it.surface is Sphere } }, "the round reaches the ball")
            val ends = made.flatEnds(body)
            assertEquals(2, ends.size, "two flat ends")
            listOf(edge.startVertex, edge.endVertex).forEach { end ->
                val off = ends.minOf { abs(it.surface.signedDistance(end.position)) }
                assertNear(0.0, off, what = "a flat end through the edge's end")
            }
        }
    }

    /** Outside the track the groove's rim curves away from the edge: an end square to the ball's path would stand out over it. */
    @Test
    fun theFilletInAnOuterRacesGrooveIsAtFullWidthToFlatEndsSquareToItsEdge() {
        val body = race(1.0)
        val picked = body.ballEdges<Torus>()
        assertEquals(2, picked.size)
        picked.forEach { edge ->
            val (made, filled) = body.filleted(edge)
            assertNear(OUTER_FILL, filled, GRID)
            val ends = made.flatEnds(body)
            assertEquals(2, ends.size, "two flat ends")
            assertEquals(body.faces.size + 3, made.faces.size, "the round, its two ends and nothing else of the cutter")
            listOf(edge.start to edge.startVertex, edge.end to edge.endVertex).forEach { (at, end) ->
                val flat = ends.minBy { abs(it.surface.signedDistance(end.position)) }
                assertNear(0.0, flat.surface.signedDistance(end.position), what = "a flat end through the edge's end")
                assertNear(1.0, abs(flat.normalAt(end.position) dot edge.curve.derivative(at).normalized()), what = "square to the edge")
            }
        }
    }

    /** Rolled from end to end of the edge and closed over by the race and the ball, it is the fillet swept along the edge. */
    @Test
    fun theFilletOverTheRimRunsOutOnTheRaceWithNoEndOfItsOwn() {
        val body = race(1.0)
        body.ballEdges<Cylinder>().forEach { edge ->
            val (_, swept) = body.filleted(edge)
            val rolled = assertNotNull(body.stoppedFlat(edge, Section.Round(FILLET), "round", Tolerance.DEFAULT, offRim = false))
            assertEquals(emptyList(), rolled.flatEnds(body).map { it.name })
            assertNear(swept, checkedProperties(rolled).volume - checkedProperties(body).volume, SAME)
        }
    }

    // A file can give the edge by the circle through its ends and middle.
    private fun Body.circular(edge: Edge): Pair<Body, Edge> {
        val a = edge.startVertex
        val b = edge.endVertex
        val arc = circleThrough(a.position, edge.midpoint, b.position)
        val start = arc.parameter(a.position)
        val end = start + (arc.parameter(b.position) - start).mod(arc.period)
        val replacement = Edge(arc, start, end, a, b)
        val changed = mapOf(edge to (replacement to false))
        return Body(faces.map { if (edge in it.edges) it.withEdges(changed) else it }) to replacement
    }

    private fun Body.rolled(edge: Edge, radius: Double) = Blends.filletMade(this, listOf(edge), radius, "round").orThrow()

    @Test
    fun bothFlatEndsTurnWithTheRoll() {
        val race = race(-1.0)
        val choices = race.ballEdges<Torus>()
        assertEquals(2, choices.size)
        choices.forEach { picked ->
            val (stock, edge) = race.circular(picked)
            val first = stock.rolled(edge, FILLET)
            val proof = stock.rolled(edge, 0.505)
            val expected = stock.rolled(edge, 0.51)
            val step = assertNotNull(FilletRefit(edge, "round").prepare(stock, first, FILLET, Tolerance.DEFAULT))
            assertTrue(step.agrees(0.505, proof))
            assertFalse(step.agrees(0.505, expected))
            val shown = assertNotNull(step.at(0.51))
            assertEquals(expected.faces.map { it.name to it.origins }, shown.faces.map { it.name to it.origins })
            assertEquals(expected.properties.area, shown.properties.area, SAME)
            assertEquals(expected.properties.volume, checkedProperties(shown).volume, SAME)
            assertNull(step.at(0.75))
        }
    }

    private fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, CheckWork.faces, Booleans.runs)

    @Test
    fun turningTheEndsReadsOnlyTheFacesAroundTheRound() {
        val race = race(-1.0)
        val (stock, edge) = race.circular(race.ballEdges<Torus>().first())
        fun count(size: Int): List<Long> {
            val others = List(size) { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it") }
            val body = Body(stock.faces + others.flatMap { it.faces })
            val first = body.rolled(edge, FILLET)
            val proof = body.rolled(edge, 0.505)
            val before = work()
            val step = assertNotNull(FilletRefit(edge, "round").prepare(body, first, FILLET, Tolerance.DEFAULT))
            assertTrue(step.agrees(0.505, proof))
            val shown = assertNotNull(step.at(0.51))
            val delta = work().zip(before, Long::minus)
            assertTrue(delta.dropLast(1).all { it > 0L })
            assertEquals(0L, delta.last())
            val last = others.last().faces.last()
            assertSame(last, shown.faceCalled(last.name))
            return delta
        }

        assertEquals(count(10), count(1_000))
    }
}
