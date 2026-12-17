package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.BallAnew
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundAnew
import dittocad.kernel.construct.Shells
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

private const val HALF = 10.0
private const val HIGH = 8.0
private const val ROUND = 1.0
private const val UP = 0.5

/**
 * The ball where four rounds of one radius meet, at a square pyramid's rounded tip, made anew as a ball where three
 * meet is: its centre where the rounds' middle lines then meet, each edge it has with a round the circle round that
 * centre square to the round's middle line. The rounds carried up the pyramid's middle line take the ball as far up. A
 * side pulled out leaves no point where the four middle lines meet: the tip is no ball then, and the move is still made.
 */
class BallOfFourRoundsTest {
    /** A square pyramid, the four edges at its tip rounded [ROUND]. */
    private fun pyramid(): Body {
        val triangle = Profile.polygon(listOf(Vec2(-HALF, 0.0), Vec2(HALF, 0.0), Vec2(0.0, HIGH)))
        val alongY = Solids.extrude(triangle, Frame(Vec3(0.0, 2 * HALF, 0.0), Vec3.X, Vec3.Z), 4 * HALF, "a").orThrow()
        val alongX = Solids.extrude(triangle, Frame(Vec3(-2 * HALF, 0.0, 0.0), Vec3.Y, Vec3.Z), 4 * HALF, "b").orThrow()
        val both = Booleans.intersect(alongY, alongX).orThrow()
        val tip = both.vertices.maxBy { it.position.z }
        return Blends.fillet(both, both.edges.filter { it.startVertex === tip || it.endVertex === tip }, ROUND, "r").orThrow()
    }

    @Test
    fun aBallWhereFourRoundsMeetIsMadeAnewWhereTheirMiddleLinesMeet() {
        val body = pyramid()
        val ball = body.faces.single { it.surface is Sphere }
        val rounds = body.faces.filter { round -> round.surface is Cylinder && round.edges.any { it in ball.edges } }
        assertEquals(BallAnew.SIDES + 1, rounds.size, "four rounds meet at the ball")
        val way = Vec3.Z * UP
        val placing = object : RoundAnew.Placing {
            override fun surfaceOf(face: Face): Surface =
                if (face in rounds) face.surface.transformed(Transform.translation(way)) else face.surface

            override fun gone(face: Face, p: Vec3): Vec3 = if (face in rounds) way else Vec3.ZERO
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
    fun aSidePulledOutTurnsTheBallIntoARidge() {
        val body = pyramid()
        val side = body.faces.single { it.name.value == "a.side1" }
        val out = side.normalAt(side.edges.first().midpoint)
        val pulled = Shells.shiftFace(body, side.name, out * UP).orThrow()
        assertTrue(pulled.faces.none { it.surface is Sphere }, "no ball is left at the tip")
        assertTrue(checkedProperties(pulled).volume > checkedProperties(body).volume, "the pulled side adds to the pyramid")
    }
}
