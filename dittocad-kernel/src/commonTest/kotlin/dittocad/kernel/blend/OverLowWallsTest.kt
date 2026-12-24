package dittocad.kernel.blend

import dittocad.kernel.assertNear
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.box
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

private const val RADIUS = 0.5
private const val HEIGHT = 0.1
private const val TIGHT = 0.3
private const val WIDE = 0.45
private const val TURN = PI / 3
private const val STEP = 0.06
private const val LEAN = 41 * PI / 180

/** A fillet of the foot of a raised letter lower than the ball runs on over the letter's low walls, and ends on them. */
class OverLowWallsTest {
    private val joint = Vec2(0.0, TIGHT)
    private val wideCentre = Vec2(0.0, TIGHT - WIDE)
    private val arcEnd = wideCentre + Vec2(-sin(TURN), cos(TURN)) * WIDE
    private val back = Vec2(-sin(TURN - LEAN), cos(TURN - LEAN)) * STEP
    private val step = arcEnd + back
    private val corner = step + Vec2(-back.y, back.x)
    private val notch = Vec2(-0.45, -0.15)

    /** The arc of [radius] round [centre] as a polynomial spline, as a letter's outline is drawn. */
    private fun drawnArc(centre: Vec2, radius: Double, from: Double, to: Double, end: Vec2): Segment = Segment.CurveTo(
        end,
        Circle(Frame(Vec3(centre.x, centre.y, 0.0), Vec3.X, Vec3.Y), radius).asCubic(from, to, Tolerance.DEFAULT.linear / 2),
    )

    /** A plate with a pad: two arcs in one smooth line, a small step, and a wall straight out from the first arc's centre at either end. */
    private fun raised(): Body {
        val outline = ProfileLoop.Path(
            Vec2(TIGHT, 0.0),
            listOf(
                drawnArc(Vec2(0.0, 0.0), TIGHT, 0.0, PI / 2, joint),
                drawnArc(wideCentre, WIDE, PI / 2, PI / 2 + TURN, arcEnd),
                Segment.LineTo(step),
                Segment.LineTo(corner),
                Segment.LineTo(notch),
                Segment.LineTo(notch * 4.0),
                Segment.LineTo(Vec2(-1.8, -1.5)),
                Segment.LineTo(Vec2(1.6, -1.5)),
                Segment.LineTo(Vec2(1.6, 0.0)),
                Segment.LineTo(Vec2(TIGHT, 0.0)),
            ),
        )
        val pad = Solids.extrude(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HEIGHT, "pad").orThrow()
        return Booleans.union(box(4.0, 4.0, 1.0, Vec3(-2.0, -2.0, -1.0), "plate"), pad).orThrow()
    }

    @Test
    fun theRoundRunsOnOverTheWallsPastTheArcsEnd() {
        val body = raised()
        val foot = body.edges.minBy { it.midpoint.distanceTo(Vec3(TIGHT / sqrt(2.0), TIGHT / sqrt(2.0), 0.0)) }
        val made = Blends.filletMade(body, listOf(foot), RADIUS, "round", chain = true).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made), "a sound solid")
        val were = body.faces.map { it.name }.toSet()
        val round = made.faces.single { it.name !in were }.surface as Torus
        assertNear(TIGHT + RADIUS, round.major)
        assertNear(filled(), MassProperties.of(made).volume - MassProperties.of(body).volume, relative = 1e-6, what = "filled:")
    }

    /** What lies under the ball rolled round the first arc's centre, from the pad's one straight wall round to the other. */
    private fun filled(): Double {
        val path = TIGHT + RADIUS
        val top = path - sqrt(HEIGHT * (2 * RADIUS - HEIGHT))
        val sweep = 2 * PI + atan2(notch.y, notch.x)
        val round = TIGHT * TIGHT * PI / 2 + WIDE * WIDE * TURN + cross(wideCentre, arcEnd - joint)
        val pad = round + cross(arcEnd, step) + cross(step, corner) + cross(corner, notch)
        return HEIGHT * (top * top * sweep - pad) / 2 + sweep * underTheBall(path, top)
    }

    /** The moment about the axis of what lies under the ball's section between its height at [top] and the floor under its centre. */
    private fun underTheBall(path: Double, top: Double): Double {
        val span = path - top
        val area = (RADIUS * RADIUS * asin(span / RADIUS) + span * (RADIUS - HEIGHT)) / 2
        val beside = (RADIUS * RADIUS * RADIUS - (RADIUS - HEIGHT) * (RADIUS - HEIGHT) * (RADIUS - HEIGHT)) / 3
        return path * (RADIUS * span - area) - (RADIUS * span * span / 2 - beside)
    }

    private fun cross(a: Vec2, b: Vec2): Double = a.x * b.y - a.y * b.x
}
