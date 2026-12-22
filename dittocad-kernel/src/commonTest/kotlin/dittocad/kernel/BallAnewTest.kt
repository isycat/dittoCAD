package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.BallAnew
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundAnew
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SpineMeeting
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.EasedSpine
import dittocad.kernel.geometry.Easing
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val LONG = 30.0
private const val DEEP = 20.0
private const val HIGH = 10.0
private const val LEAN = 0.2
private const val ROUND = 2.0
private const val ALONG = 0.5

/**
 * The ball where three rounds of one radius meet at a block's corner, made anew where a move leaves its rounds: its
 * centre where their middle lines then meet, and each edge it has with a round the circle round that centre square to
 * the round's middle line. Two rounds carried along the third's middle line by as much take the ball that far along it.
 */
class BallAnewTest {
    /** A block, its +x and +y walls leaning out, the three edges at their top corner rounded [ROUND]. */
    private fun block(): Body {
        val alongY = Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(LONG, 0.0), Vec2(LONG + LEAN * HIGH, HIGH), Vec2(0.0, HIGH))),
            Frame(Vec3(0.0, 2 * DEEP, 0.0), Vec3.X, Vec3.Z),
            2 * LONG,
            "a",
        ).orThrow()
        val alongX = Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(DEEP, 0.0), Vec2(DEEP + LEAN * HIGH, HIGH), Vec2(0.0, HIGH))),
            Frame(Vec3(-LONG / 2, 0.0, 0.0), Vec3.Y, Vec3.Z),
            2 * LONG,
            "c",
        ).orThrow()
        val both = Booleans.intersect(alongY, alongX).orThrow()
        val corner = both.vertices.filter { it.position.z > HIGH - 1e-9 }.maxBy { it.position.x + it.position.y }
        return Blends.fillet(both, both.edges.filter { it.startVertex === corner || it.endVertex === corner }, ROUND, "r").orThrow()
    }

    @Test
    fun aBallMadeAnewSitsWhereItsRoundsMiddleLinesMeet() {
        val body = block()
        val ball = body.faces.single { it.surface is Sphere }
        val rounds = body.faces.filter { round -> round.surface is Cylinder && round.edges.any { it in ball.edges } }
        assertEquals(BallAnew.SIDES, rounds.size, "three rounds meet at the ball")
        // The round between the two walls stays; the two along the top go along its middle line, as far as it says.
        val staying = rounds.single { round -> (round.surface as Cylinder).frame.z.z.let { kotlin.math.abs(it) > 0.5 } }
        val way = (staying.surface as Cylinder).frame.z.normalized() * ALONG
        val placing = object : RoundAnew.Placing {
            override fun surfaceOf(face: Face): Surface =
                if (face === staying || face !in rounds) face.surface else face.surface.transformed(Transform.translation(way))

            override fun gone(face: Face, p: Vec3): Vec3 = if (face === staying || face !in rounds) Vec3.ZERO else way
        }
        val made = BallAnew(ball, ball.surface as Sphere, rounds.map { listOf(it) }, Tolerance.DEFAULT).made(placing)
        val was = ball.surface as Sphere
        val now = made.surface as Sphere
        assertNear(was.frame.origin + way, now.frame.origin, 1e-9, "the ball's centre:")
        assertNear(was.radius, now.radius, what = "the ball's radius:")
        rounds.forEach { round ->
            val edge = ball.edges.single { it in round.edges }
            val circle = made.touching(edge, round, placing.surfaceOf(round)) as Circle
            val axis = (placing.surfaceOf(round) as Cylinder).frame
            assertNear(now.frame.origin, circle.frame.origin, 1e-9, "${round.name.value}'s circle round the centre:")
            assertTrue((circle.frame.z cross axis.z).length < 1e-9, "${round.name.value}'s circle square to its middle line")
            listOf(0.0, 1.0, 2.0, 3.0).map(circle::point).forEach { p ->
                assertNear(0.0, now.signedDistance(p), what = "on the ball:")
                assertNear(0.0, placing.surfaceOf(round).signedDistance(p), what = "on ${round.name.value}:")
            }
        }
    }

    @Test
    fun onlyTheRoundsTouchingTheBallArePlaced() {
        val corner = block()
        val ball = corner.faces.single { it.surface is Sphere }
        val sphere = ball.surface as Sphere
        val shift = Transform.translation(Vec3.Z * ALONG)
        val counts = listOf(10, 1000).map { size ->
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (LONG + DEEP * it), "box$it").faces }
            val model = Body(corner.faces + others)
            val rounds = model.facesBeside(ball)
            var visits = 0
            val placing = object : RoundAnew.Placing {
                override fun surfaceOf(face: Face): Surface {
                    visits++
                    assertTrue(face in rounds)
                    return face.surface.transformed(shift)
                }

                override fun gone(face: Face, p: Vec3): Vec3 = shift.translation
            }
            val made = BallAnew(ball, sphere, rounds.map { listOf(it) }, Tolerance.DEFAULT).made(placing)
            assertNear(shift.point(sphere.frame.origin), (made.surface as Sphere).frame.origin, Tolerance.DEFAULT.linear)
            visits
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aShallowFanHasOneCommonCentre() {
        val corner = Vec3(1.0, 2.0, 3.0)
        val axes = listOf(Vec3.X, Vec3(1.0, 0.001, 0.0), Vec3(1.0, 0.0, 0.001))
        val lines = axes.map { axis -> Line(corner, axis.normalized()) }
        val centre = SpineMeeting(lines, Tolerance.DEFAULT).near(corner - Vec3.X)
        assertNear(corner, centre, Tolerance.DEFAULT.linear)
    }

    @Test
    fun aSmallStepAloneDoesNotProveTheLinesMeet() {
        val fit = Tolerance.DEFAULT
        val lines = listOf(
            Line(Vec3.Y * (0.9 * fit.linear), Vec3.X),
            Line(-Vec3.Y * (0.9 * fit.linear), Vec3.X),
            Line(Vec3.ZERO, Vec3(4.0, 1.0, 0.0).normalized()),
        )
        val centre = SpineMeeting(lines, fit).near(Vec3(4.0, 0.32, 0.0) * fit.linear)
        assertTrue(lines.all { it.point(it.parameter(centre)).distanceTo(centre) <= fit.linear })
    }

    @Test
    fun aBallTouchesTheSweptRoundOnItsNormalSection() {
        val body = block()
        val ball = body.faces.single { it.surface is Sphere }
        val sphere = ball.surface as Sphere
        val rounds = body.facesBeside(ball).toList()
        val swept = rounds.first()
        val axis = (swept.surface as Cylinder).frame
        val centre = sphere.frame.origin + Vec3.Z * ALONG
        val frame = Frame(centre - axis.x * LONG, axis.x, axis.z)
        val path = Ellipse(frame, LONG, DEEP)
        val guide = Plane(frame.copy(origin = centre + frame.z * ROUND))
        val pipe = Pipe(path, ROUND, guide, 0.0)
        val move = Transform.translation(centre - sphere.frame.origin)
        val placing = object : RoundAnew.Placing {
            override fun surfaceOf(face: Face): Surface = if (face === swept) pipe else face.surface.transformed(move)

            override fun gone(face: Face, p: Vec3): Vec3 = move.translation
        }
        val made = BallAnew(ball, sphere, rounds.map { listOf(it) }, Tolerance.DEFAULT).made(placing)
        val edge = ball.edges.single { it in swept.edges }
        val section = made.touching(edge, swept, pipe) as Circle
        assertNear(centre, (made.surface as Sphere).frame.origin, Tolerance.DEFAULT.linear)
        assertNear(centre, section.frame.origin, Tolerance.DEFAULT.linear)
        assertTrue((section.frame.z cross path.derivative(0.0).normalized()).length <= Tolerance.DEFAULT.angular)
        assertNear(ROUND, section.radius)
        val middle = section.point(section.parameter(edge.midpoint))
        assertNear(0.0, pipe.signedDistance(middle), Tolerance.DEFAULT.linear)
        val law = Easing(ROUND, ROUND + ALONG, ALONG, HIGH)
        val spine = EasedSpine(Line(centre, axis.z), Vec3.ZERO, 0.0, law, 0.0..HIGH)
        val eased = Pipe(spine, ROUND, guide, 0.0, law = law)
        val steady = object : RoundAnew.Placing by placing {
            override fun surfaceOf(face: Face): Surface = if (face === swept) eased else placing.surfaceOf(face)
        }
        val onEnd = BallAnew(ball, sphere, rounds.map { listOf(it) }, Tolerance.DEFAULT).made(steady)
        assertNear(centre, (onEnd.surface as Sphere).frame.origin, Tolerance.DEFAULT.linear)
        val wrong = object : RoundAnew.Placing by placing {
            override fun surfaceOf(face: Face): Surface = if (face === swept) pipe.copy(radius = ROUND + ALONG) else placing.surfaceOf(face)
        }
        val invalid = outcomeOf { BallAnew(ball, sphere, rounds.map { listOf(it) }, Tolerance.DEFAULT).made(wrong) }
        assertIs<Outcome.Failed>(invalid)
    }
}
