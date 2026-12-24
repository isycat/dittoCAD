package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer at the foot of a ridge's round end alone, where the foot runs on smoothly along the ridge's straight sides:
 * past its ends the chamfer keeps bending the way the round end does, and its one face narrows to nothing where the
 * sides cut it off. It adds no flat face across its ends.
 */
class ChamferRunningOutTest {
    /** A plate with half a bar lying on it, one end of the bar half a ball of the bar's own radius. */
    private fun ridged(): Body {
        val plate = Solids.box(Vec3(40.0, 40.0, 5.0), "plate", Frame(Vec3(-20.0, -20.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val outline = ProfileLoop.Path(
            Vec2(0.0, -RADIUS),
            listOf(
                Segment.ArcTo(Vec2(RADIUS, 0.0), Vec2(0.0, 0.0), true),
                Segment.LineTo(Vec2(RADIUS, LONG)),
                Segment.LineTo(Vec2(0.0, LONG)),
                Segment.LineTo(Vec2(0.0, -RADIUS)),
            ),
        )
        val along = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val bar = Solids.revolve(Profile(outline), Frame(Vec3.ZERO, Vec3.Z, Vec3.X), along, 2 * PI, "bar").orThrow()
        return Booleans.union(plate, bar).orThrow()
    }

    /** Of each ring the cone fills about the ball's upright axis, [along] what length of it, by its radius and the ball's there. */
    private fun filled(along: (Double, Double) -> Double): Double {
        val turn = 2 * asin(SIZE / 2 / RADIUS)
        val (top, inner) = RADIUS * sin(turn) to RADIUS * cos(turn)
        val layer = top / STEPS
        return (0 until STEPS).sumOf { i ->
            val z = (i + 0.5) * layer
            val ball = sqrt(RADIUS * RADIUS - z * z)
            val outer = RADIUS + SIZE + (inner - RADIUS - SIZE) * z / top
            val ring = (outer - ball) / STEPS
            (0 until STEPS).sumOf { k ->
                val out = ball + (k + 0.5) * ring
                along(out, ball) * ring
            } * layer
        }
    }

    /** Past an end of the half turn a ring lies outside the bar until it comes within the bar's half width at its height. */
    private fun pastAnEnd(out: Double, ball: Double) = out * (PI / 2 - asin(ball / out))

    @Test
    fun aRoundEndsFootChamferNarrowsToNothingOnTheSidesBesideIt() {
        val body = ridged()
        val foot = body.edges.single { it.curve is Circle && abs(it.midpoint.z) < NEAR && it.midpoint.x < -NEAR }
        val made = Blends.chamfer(body, listOf(foot), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size, "one face more: ${made.faces.map { it.name }}")
        val whole = filled { out, ball -> out * PI + 2 * pastAnEnd(out, ball) }
        assertEquals(whole, MassProperties.of(made).volume - MassProperties.of(body).volume, 1e-4)
    }

    /**
     * The foot of the round end and of one straight side beside it, chamfered as one: past the round end's other end,
     * where nothing more is picked, it narrows to nothing as the round end's alone does.
     */
    @Test
    fun aRunsLastEdgeNarrowsToNothingToo() {
        val body = ridged()
        val feet = body.edges.filter { abs(it.midpoint.z) < NEAR && abs(it.midpoint.y) < RADIUS + NEAR && abs(it.midpoint.x) < LONG - NEAR }
        val round = feet.single { it.curve is Circle }
        val side = feet.first { it.curve is Line }
        val made = Blends.chamfer(body, listOf(round, side), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        val whole = filled { out, ball -> LONG + out * PI + pastAnEnd(out, ball) }
        assertEquals(whole, MassProperties.of(made).volume - MassProperties.of(body).volume, 1e-4)
    }

    /** A quarter turn as a file draws one: one cubic, bending a fiftieth less at its ends than the circle it follows. */
    private val quarter = BSplineCurve(
        3,
        listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0),
        listOf(
            Vec3(-RADIUS, 0.0, 0.0),
            Vec3(-RADIUS, -RADIUS * QUARTER, 0.0),
            Vec3(-RADIUS * QUARTER, -RADIUS, 0.0),
            Vec3(0.0, -RADIUS, 0.0),
        ),
    )

    /** An upright boss on a plate, its round end running on for a little into an arc that bends almost alike, then straight. */
    private fun bossed(): Body {
        val plate = Solids.box(Vec3(60.0, 60.0, 5.0), "plate", Frame(Vec3(-30.0, -30.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val (turn, away) = Vec2(sin(LITTLE), -cos(LITTLE)) to Vec2(cos(LITTLE), sin(LITTLE))
        val centre = Vec2(0.0, WIDER - RADIUS)
        val parted = centre + turn * WIDER
        val outline = ProfileLoop.Path(
            Vec2(-RADIUS, 0.0),
            listOf(
                Segment.CurveTo(Vec2(0.0, -RADIUS), quarter),
                Segment.ArcTo(parted, centre, true),
                Segment.LineTo(parted + away * LONG),
                Segment.LineTo(Vec2((parted + away * LONG).x, LONG)),
                Segment.LineTo(Vec2(-RADIUS, LONG)),
                Segment.LineTo(Vec2(-RADIUS, 0.0)),
            ),
        )
        val boss = Solids.extrude(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), LONG, "boss").orThrow()
        return Booleans.union(plate, boss).orThrow()
    }

    /** What a cone round the round end fills outside the boss, whose wall lies [wall] from the axis at each angle past an end. */
    private fun beside(wall: (Double) -> Double): Double {
        val step = PI / 2 / STEPS
        return (0 until STEPS).map { wall((it + 0.5) * step) }.takeWhile { it < RADIUS + SIZE }.sumOf { near ->
            val far = RADIUS + SIZE
            (far * (far * far - near * near) / 2 - (far * far * far - near * near * near) / 3) * step
        }
    }

    @Test
    fun aRunsLastEdgeIsCarriedPastAnArcThatBendsAlmostAlike() {
        val body = bossed()
        val feet = body.edges.filter { edge -> abs(edge.midpoint.z) < NEAR && edge.midpoint.length < LONG }
        val round = feet.single { it.curve is BSplineCurve }
        val side = feet.single { it.curve is Line && abs(it.midpoint.x + RADIUS) < NEAR }
        val made = Blends.chamfer(body, listOf(round, side), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(body.faces.size + 2, made.faces.size, "a face for each edge: ${made.faces.map { it.name }}")
        val off = WIDER - RADIUS
        val parting = atan2(WIDER * sin(LITTLE), WIDER * cos(LITTLE) - off)
        val arc = { at: Double -> off * -cos(at) + sqrt(WIDER * WIDER - off * off * sin(at) * sin(at)) }
        val straight = { at: Double -> (WIDER - off * cos(LITTLE)) / cos(at - LITTLE) }
        val whole = LONG * SIZE * SIZE / 2 + beside { RADIUS } + beside { if (it < parting) arc(it) else straight(it) }
        assertEquals(whole, MassProperties.of(made).volume - MassProperties.of(body).volume, whole * HUNDREDTH)
    }

    private companion object {
        /** The radius [quarter] bends round at its end, but for a thousandth. */
        const val WIDER = 3.069

        /** How far along its tangents a cubic's middle poles lie to follow a quarter turn. */
        const val QUARTER = 0.5523
        const val HUNDREDTH = 0.01
        const val LITTLE = 0.17
        const val LONG = 10.0
        const val RADIUS = 3.0
        const val SIZE = 0.5
        const val STEPS = 1000
        const val NEAR = 1e-6
    }
}
