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
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A round boss on a plate, with a shallow cone ring round its foot narrower than the fillet laid along the foot: the
 * ball touching the boss and the cone would touch the cone past its rim, under the plate. The ball that rolls touches
 * the boss and the plate, passing over the ring, which lies under the fillet: the boss comes out as one built with no
 * ring and filleted to the plate. A ring wide enough for the ball keeps it, the fillet laid between boss and cone.
 */
class FilletOverANarrowRingTest {
    @Test
    fun theBallRollsOverANarrowRingOntoThePlate() {
        val bare = boss(ring = null)
        val plain = Blends.fillet(bare, listOf(foot(bare)), RADIUS, "f").orThrow()
        for (ring in listOf(0.05, 0.2, 0.35)) {
            val body = boss(ring)
            val filleted = Blends.fillet(body, listOf(foot(body)), RADIUS, "f").orThrow()
            assertEquals(emptyList(), BodyCheck.findings(filleted).map { it.message }, "ring $ring: the check")
            assertEquals(plain.faces.map { it.name }.toSet(), filleted.faces.map { it.name }.toSet(), "ring $ring: the faces")
            assertNear(plain.properties.volume, filleted.properties.volume, 1e-9, "ring $ring, beside the boss with none:")
        }
    }

    @Test
    fun aRingTheBallFitsOnKeepsIt() {
        val body = boss(ring = 0.6)
        val filleted = Blends.fillet(body, listOf(foot(body)), RADIUS, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted).map { it.message }, "the check")
        assertEquals(setOf("f[a.side0|c.side0]"), filleted.faces.map { it.name.value }.filter { it.startsWith("f[") }.toSet(), "the fillet")
    }

    /** The edge round the boss's foot. */
    private fun foot(body: Body): Edge = body.edges.single { edge ->
        edge.midpoint.z < 1.0 && body.faces.any { edge in it.edges && (it.surface as? Cylinder)?.radius == BOSS }
    }

    /** The boss on the plate, with a cone ring round its foot [ring] wide if not null. */
    private fun boss(ring: Double?): Body {
        val plate = Solids.box(Vec3(40.0, 40.0, 5.0), "b", Frame(Vec3(-20.0, -20.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val boss = Solids.cylinder(BOSS, 10.0, "a", Frame(Vec3.ZERO, Vec3.X, Vec3.Y)).orThrow()
        val both = Booleans.union(plate, boss).orThrow()
        if (ring == null) return both
        // Drawn as height and distance from the axis: the cone falls from inside the boss to the plate at its rim.
        val rim = Vec2(0.0, BOSS + ring)
        val inside = BOSS / 2
        val section = ProfileLoop.Path(
            rim,
            listOf(Segment.LineTo(Vec2(0.0, inside)), Segment.LineTo(Vec2((BOSS + ring - inside) / SLOPE, inside)), Segment.LineTo(rim)),
        )
        val cone = Solids.revolve(Profile(section), Frame(Vec3.ZERO, Vec3.Z, Vec3.X), Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "c")
        return Booleans.union(both, cone.orThrow()).orThrow()
    }

    private companion object {
        const val BOSS = 10.0
        const val RADIUS = 0.5

        // How far the cone runs out for each unit it falls.
        const val SLOPE = 4.6
    }
}
