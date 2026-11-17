package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.BallAnew
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundAnew
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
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
}
