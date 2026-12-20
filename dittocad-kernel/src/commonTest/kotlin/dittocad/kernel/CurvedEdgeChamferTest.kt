package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer on the edge where a cylinder meets a sphere at a corner: its contacts are offset curves on each face, a
 * circle on the cylinder and a circle on the sphere, each the distance from the edge, and the chamfer ruled straight between them: a cone.
 */
class CurvedEdgeChamferTest {
    @Test
    fun aChamferWhereACylinderMeetsASphereRulesBetweenTwoCircles() {
        // A post of radius 5 and height 10 capped by a ball of radius 8 whose centre lies on the axis below the top.
        val (radius, height, ball, distance) = listOf(5.0, 10.0, 8.0, 1.0)
        val centre = height - sqrt(ball * ball - radius * radius)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(radius, 0.0)),
                    Segment.LineTo(Vec2(radius, height)),
                    Segment.ArcTo(Vec2(0.0, centre + ball), Vec2(0.0, centre), true),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        )
        val capped = Solids.revolve(profile, Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "r").orThrow()
        val rim = capped.edges.filter { edge ->
            capped.faces.filter { edge in it.edges }.map { it.surface }.let { s -> s.any { it is Cylinder } && s.any { it is Sphere } }
        }
        assertEquals(1, rim.size, "one rim where the post meets its cap")
        val chamfered = Blends.chamfer(capped, rim, distance, "c").orThrow()
        assertTrue(chamfered.faces.any { it.surface is Cone }, "the chamfer rules straight between its contacts as a cone")
        // On the cylinder the contact lies the distance down the post; on the ball, the distance from the rim, a chord
        // of the ball's meridian. Between them the solid is a frustum; above, a cap of the ball; below, the post.
        val onBall = atan2(height - centre, radius) + 2 * asin(distance / (2 * ball))
        val (x, y) = ball * cos(onBall) to centre + ball * sin(onBall)
        val (low, frustum, cap) = Triple(height - distance, y - (height - distance), centre + ball - y)
        val expected = PI * radius * radius * low + PI * frustum / 3 * (radius * radius + radius * x + x * x) +
            PI * cap * cap * (3 * ball - cap) / 3
        assertNear(expected, checkedProperties(chamfered).volume, 1e-12)
    }
}
