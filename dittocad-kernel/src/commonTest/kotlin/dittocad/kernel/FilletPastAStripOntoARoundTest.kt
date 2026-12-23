package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ball on a shaft, a round easing the ball into the shaft, and a groove across the ball whose floor comes out on the
 * ball a little short of that round: the strip of the ball between the groove's edge and the round is narrower than a
 * fillet laid along the edge. The ball of the fillet passes over the strip and rests on the round, so the fillet lies
 * between the groove's floor and the round, smooth with both, and nothing is left of the strip under it: no step
 * stands where the round was cut back to the ball's own surface.
 */
class FilletPastAStripOntoARoundTest {
    @Test
    fun theBallRollsPastTheStripOntoTheRound() {
        val body = groovedBall()
        val edge = lip(body)
        val filleted = Blends.filletMade(body, listOf(edge), RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted).map { it.message }, "the check")
        val fillet = filleted.faces.single { it.name.value.startsWith("f[") }
        val beside = fillet.edges.flatMap { edge -> filleted.facesOn(edge).filter { it !== fillet }.map { edge to it } }
        assertEquals(
            setOf(Cylinder::class, Torus::class, Plane::class),
            beside.map { it.second.surface::class }.toSet(),
            "the fillet lies between the floor and the round, and ends on the groove's walls",
        )
        beside.filter { it.second.surface !is Plane }.forEach { (contact, face) ->
            assertTrue(smoothAt(contact, fillet, face), "the fillet runs smoothly into ${face.name.value}")
        }
    }

    private fun smoothAt(edge: Edge, a: Face, b: Face): Boolean =
        abs(abs(a.normalAt(edge.midpoint) dot b.normalAt(edge.midpoint)) - 1.0) <= SMOOTH

    /** The groove's edge on the ball, on the shaft's side. */
    private fun lip(body: Body): Edge = body.edges.single { edge ->
        val kinds = body.facesOn(edge).map { it.surface }
        edge.midpoint.x < 0.0 && kinds.any { it is Sphere } && kinds.any { (it as? Cylinder)?.radius == GROOVE }
    }

    /** The ball at the origin on a shaft along -x, eased into it by a round, a groove cut across it along y. */
    private fun groovedBall(): Body {
        // Drawn as distance along the shaft and from its axis: the round's circle touches the ball from outside.
        val centre = Vec2(-sqrt((BALL + ROUND) * (BALL + ROUND) - (SHAFT + ROUND) * (SHAFT + ROUND)), SHAFT + ROUND)
        val seam = centre * (BALL / (BALL + ROUND))
        val outline = ProfileLoop.Path(
            Vec2(BALL, 0.0),
            listOf(
                Segment.ArcTo(seam, Vec2(0.0, 0.0), counterclockwise = true),
                Segment.ArcTo(Vec2(centre.x, SHAFT), centre, counterclockwise = false),
                Segment.LineTo(Vec2(-LENGTH, SHAFT)),
                Segment.LineTo(Vec2(-LENGTH, 0.0)),
                Segment.LineTo(Vec2(BALL, 0.0)),
            ),
        )
        val ball = Solids.revolve(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "b")
        val groove = Solids.cylinder(GROOVE, WIDTH, "g", Frame(Vec3(0.0, -WIDTH / 2, GROOVE + FLOOR), Vec3.Z, Vec3.X))
        return Booleans.subtract(ball.orThrow(), groove.orThrow()).orThrow()
    }

    private companion object {
        const val BALL = 4.5
        const val SHAFT = 2.0
        const val ROUND = 1.0
        const val LENGTH = 10.0
        const val GROOVE = 6.5
        const val WIDTH = 2.0

        // How far from the ball's centre the groove's floor passes.
        const val FLOOR = 1.5
        const val RADIUS = 0.5
        const val SMOOTH = 1e-6
    }
}
