package dittocad.kernel

import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A bottle's profile turned about its axis: a cylinder, a B-spline band that turns smoothly from it into a cone, the
 * cone. Moved alone, each band takes the bands either side with it where it meets them, and they still meet it
 * smoothly; their far sides stay where they were, and the body is sound. The audit of a beer bottle's file (its bands
 * written so) is what this stands for.
 */
class SmoothNeighbourMoveTest {
    @Test
    fun eachBandMovedAloneStillMeetsItsNeighboursSmoothly() {
        val body = bottle()
        val kinds = listOf(Cylinder::class, BSplineSurface::class, Cone::class)
        kinds.forEach { kind ->
            val band = body.faces.single { kind.isInstance(it.surface) }
            listOf(MOVE, -MOVE).forEach { by ->
                val what = "${kind.simpleName} moved $by:"
                val moved = Shells.moveFace(body, band.name, by).orThrow()
                val volume = checkedProperties(moved).volume - checkedProperties(body).volume
                // The band goes all the way, its neighbours part of the way: the volume grows by more than the band's
                // share and less than the band's and its neighbours' all moved.
                val share = band.boundedArea() * by
                val most = neighbours(body, band).sumOf { face -> face.boundedArea() } * abs(by) + abs(share)
                assertTrue(volume * by > 0.0 && abs(volume) >= abs(share) * SHARE && abs(volume) <= most, "$what volume grew by $volume")
                assertSmoothWhereItWas(body, moved, band, what)
            }
        }
    }

    @Test
    fun theBandsBesideAreMadeReadyOnceForEveryStepOfADrag() {
        // Each step of a drag moves the band from the body as it was: the bands beside it are made ready to be carried
        // at the first step, its wall run on with them, and each step after carries them from there.
        val body = bottle()
        val band = body.faces.single { it.surface is BSplineSurface }.name
        val readied = MoveWork.sidesReadied
        val first = Shells.moveFace(body, band, MOVE).orThrow()
        val atFirst = MoveWork.sidesReadied - readied
        assertTrue(atFirst > 0, "bands beside the band made ready at the first step")
        val steps = (2..STEPS).map { step -> Shells.moveFace(body, band, MOVE * step / STEPS).orThrow() }
        assertEquals(atFirst, MoveWork.sidesReadied - readied, "bands made ready over $STEPS steps")
        assertEquals(checkedProperties(first).volume, checkedProperties(Shells.moveFace(body, band, MOVE).orThrow()).volume)
        assertTrue(steps.all { checkedProperties(it).volume > checkedProperties(body).volume }, "each step moves the band out")
    }

    @Test
    fun aBandBesideIsCarriedOnceForEachDistanceAsked() {
        // The trial moves of one move, and a drag that comes back to where it was, ask a side carried as far again:
        // it is carried once and kept.
        val body = bottle()
        val band = body.faces.single { it.surface is BSplineSurface }.name
        val carried = MoveWork.sidesCarried
        val first = Shells.moveFace(body, band, MOVE).orThrow()
        val once = MoveWork.sidesCarried - carried
        assertTrue(once > 0, "the bands beside carried at the first move")
        val again = Shells.moveFace(body, band, MOVE).orThrow()
        assertEquals(once, MoveWork.sidesCarried - carried, "sides carried for the same move twice")
        assertEquals(checkedProperties(first).volume, checkedProperties(again).volume)
    }

    /** Every edge of [moved] where two faces met smoothly in [body] still runs between faces that meet smoothly. */
    private fun assertSmoothWhereItWas(body: Body, moved: Body, band: Face, what: String) {
        val tolerance = Tolerance.DEFAULT
        val named = moved.faces.associateBy { it.name }
        neighbours(body, band).forEach { neighbour ->
            val now = named.getValue(neighbour.name)
            val edges = named.getValue(band.name).edges.filter { it in now.edges }
            assertTrue(edges.isNotEmpty(), "$what ${neighbour.name} still meets the band")
            edges.forEach { edge ->
                assertTrue(smoothAlong(edge, named.getValue(band.name), now, tolerance), "$what smooth with ${neighbour.name}")
            }
        }
    }

    /** The faces of [body] that meet [band] smoothly. */
    private fun neighbours(body: Body, band: Face): List<Face> = body.faces.filter { other ->
        other !== band && band.edges.any { it in other.edges && smoothAlong(it, band, other, Tolerance.DEFAULT) }
    }

    /**
     * The bottle: a floor of radius [RADIUS], a cylinder up to [SHOULDER], a cubic band that leaves the cylinder upright
     * and runs into the cone at [NECK] along the cone's own slope, the cone up to the flat top.
     */
    private fun bottle(): Body {
        val (foot, neck, top) = listOf(Vec2(RADIUS, SHOULDER), Vec2(NECK_RADIUS, NECK), Vec2(TOP_RADIUS, HEIGHT))
        val slope = (top - neck).let { it * (1.0 / it.length) }
        val band = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
            listOf(foot, foot + Vec2(0.0, REACH), neck - slope * REACH, neck).map { Vec3(it.x, it.y, 0.0) },
        )
        val outline = listOf(
            Segment.LineTo(Vec2(RADIUS, 0.0)),
            Segment.LineTo(foot),
            Segment.CurveTo(neck, band),
            Segment.LineTo(top),
            Segment.LineTo(Vec2(0.0, HEIGHT)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        )
        return Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(0.0, 0.0), outline)),
            Frame.WORLD,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "bottle",
        )
            .orThrow()
    }

    private companion object {
        const val RADIUS = 30.0
        const val SHOULDER = 20.0
        const val NECK_RADIUS = 20.0
        const val NECK = 35.0
        const val TOP_RADIUS = 14.0
        const val HEIGHT = 60.0
        const val REACH = 5.0
        const val MOVE = 0.05
        const val STEPS = 4

        /** How much of the band's own share of the volume a move at least makes: the neighbours only add to it. */
        const val SHARE = 0.99
    }
}
