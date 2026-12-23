package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The rim of a knob's groove, far tighter than the chamfer asked for: near its ends no section square to it reaches the
 * distance, and the bevel is made as a ball of one size rolls along the groove's wall and the cone, holding the distance
 * at the rim's middle.
 */
class RolledChamferTest {
    /** A knob with a cone at either end and one groove along it. */
    private fun knob(): Body {
        val half = Profile.polygon(
            listOf(
                Vec2(0.0, -HIGH),
                Vec2(RADIUS - HIGH + LAND, -HIGH),
                Vec2(RADIUS, -LAND),
                Vec2(RADIUS, LAND),
                Vec2(RADIUS - HIGH + LAND, HIGH),
                Vec2(0.0, HIGH),
            ),
        )
        val turned = Solids.revolve(half, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "knob").orThrow()
        val tool = Solids.cylinder(GROOVE, 4 * HIGH, "groove", Frame(Vec3(RADIUS, 0.0, -2 * HIGH), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(turned, tool).orThrow()
    }

    private fun Body.cone(): Face = faces.first { it.surface is Cone && it.edges.all { edge -> edge.midpoint.z > 0 } }

    private fun Body.rim(): Edge = cone().edges.first { edge -> facesOn(edge).any { it.name.value.startsWith("groove") } }

    @Test
    fun theRimOfAGrooveTighterThanTheChamferIsCutAsABallRollsAlongIt() {
        val body = knob()
        val rim = body.rim()
        val made = Blends.chamfer(body, listOf(rim), SIZE, "chamfer").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT))
        val bevel = made.faces.single { it.surface is BSplineSurface }

        // The groove's bottom meets the bevel the asked distance below the rim's middle.
        val middle = Vec3(RADIUS - GROOVE, 0.0, LAND + GROOVE)
        assertTrue(rim.midpoint.distanceTo(middle) < Tolerance.DEFAULT.linear)
        assertTrue(abs(bevel.surface.signedDistance(middle - Vec3.Z * SIZE)) < Tolerance.DEFAULT.linear)

        // Everywhere along the wall the ball's middle lies as deep under the cone as under the groove.
        val depth = SIZE * tan(3 * PI / 8)
        val onWall = made.edges.filter { edge ->
            made.facesOn(edge).let {
                bevel in it &&
                    it.any { side -> side.name.value.startsWith("groove") }
            }
        }
        assertTrue(onWall.isNotEmpty())
        onWall.flatMap { edge -> (0..4).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / 4) } }.forEach { p ->
            val out = Vec3(p.x - RADIUS, p.y, 0.0).normalized()
            val centre = p + out * depth
            val height = RADIUS + LAND - sqrt(centre.x * centre.x + centre.y * centre.y) - depth * sqrt(2.0)
            assertEquals(height, centre.z, 2 * Tolerance.DEFAULT.linear)
        }
    }

    private companion object {
        const val RADIUS = 5.0
        const val HIGH = 1.0
        const val LAND = 0.7
        const val GROOVE = 0.05
        const val SIZE = 0.5
    }
}
