package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Two ring sectors standing on a cone, as two spokes of a wheel on its hub, their outer walls on one cylinder about the
 * cone's axis: the fillet round one's foot leaves its contact on the cone on the circle the other's fillet touches the
 * cone along. The ball rolling round the second's foot touches that contact only where the first stands, far round the
 * circle from where it rolls, so filleting one after the other is filleting both at once (a hub of the reference RC buggy
 * file).
 */
class FilletRoundTheSameCircleTest {
    @Test
    fun theSecondSpokesFootIsFilletedAfterTheFirsts() {
        val body = spokes()
        val first = Blends.fillet(body, listOf(foot(body, FIRST)), SMALL, "a").orThrow()
        val both = Blends.fillet(first, listOf(foot(first, SECOND)), SMALL, "b").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(both).map { it.message }, "the check")
        val together = Blends.fillet(body, listOf(foot(body, FIRST), foot(body, SECOND)), SMALL, "c").orThrow()
        assertNear(together.properties.volume, both.properties.volume, 1e-9, "beside both filleted at once:")
    }

    /** The cone about x, rising [TILT] along x for each unit out, with two sectors standing on it, at [FIRST] and [SECOND]. */
    private fun spokes(): Body {
        val path = ProfileLoop.Path(
            Vec2(-THICK, 0.0),
            listOf(Segment.LineTo(Vec2(-THICK, SIDE)), Segment.LineTo(Vec2(TILT * SIDE, SIDE)), Segment.LineTo(Vec2(0.0, 0.0))),
        )
        val hub = Solids.revolve(
            Profile(path),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Y),
            Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
            2 * PI,
            "h",
        ).orThrow()
        return listOf(FIRST, SECOND).foldIndexed(hub) { index, made, from ->
            Booleans.union(made, sector(from, "s$index")).orThrow()
        }
    }

    /** The edge where the outer wall of the sector starting at angle [from] meets the cone. */
    private fun foot(body: Body, from: Double): Edge = body.edges.single { edge ->
        val circle = edge.curve as? Circle
        val mid = edge.midpoint
        circle != null && abs(circle.radius - OUTER) < 1e-9 && abs(mid.x - TILT * OUTER) < 1e-9 && atan2(mid.z, mid.y) in from..from + TURN
    }

    /** A ring sector about x from [INNER] to [OUTER] through [TURN] from the angle [from], from inside the cone to [HIGH]. */
    private fun sector(from: Double, name: String): Body {
        val at = { radius: Double, angle: Double -> Vec2(radius * cos(angle), radius * sin(angle)) }
        val to = from + TURN
        val path = ProfileLoop.Path(
            at(INNER, from),
            listOf(
                Segment.LineTo(at(OUTER, from)),
                Segment.ArcTo(at(OUTER, to), Vec2(0.0, 0.0), true),
                Segment.LineTo(at(INNER, to)),
                Segment.ArcTo(at(INNER, from), Vec2(0.0, 0.0), false),
            ),
        )
        return Solids.extrude(Profile(path), Frame(Vec3(-THICK, 0.0, 0.0), Vec3.Y, Vec3.Z), HIGH + THICK, name).orThrow()
    }

    private companion object {
        const val SIDE = 20.0
        const val TILT = 0.2
        const val THICK = 2.0
        const val INNER = 10.0
        const val OUTER = 15.0
        const val HIGH = 3.0
        const val SMALL = 0.5
        const val TURN = PI / 3
        const val FIRST = 0.0
        const val SECOND = 2 * PI / 3
    }
}
