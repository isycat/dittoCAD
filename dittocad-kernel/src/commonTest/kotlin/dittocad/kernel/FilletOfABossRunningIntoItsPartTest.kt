package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A boss standing out from the round side of a part, its end rounded where it meets the boss's sides (Wabeco Pièce de
 * serrage, Fillet 4): the boss's outline is a half circle run on into two straight sides, its lower side sloping down a
 * few degrees towards the part, so the part's flat bottom cuts it off just past the half circle. The round's straight
 * pieces run on into its arc, their cylinders and its torus sharing a section slanted to every axis; the lower round
 * keeps its surface past the short sloping side, over the bottom falling away below it, and both straight rounds run
 * into the part's round side. Each ends on that side, and nothing of the part within it is cut.
 */
class FilletOfABossRunningIntoItsPartTest {
    @Test
    fun theBossEndsRoundsEndOnThePartsRoundSide() {
        val edges = part.edges.filter { edge ->
            abs(edge.midpoint.y + HALF) < 1e-9 && hypot(edge.midpoint.x, edge.midpoint.y) > PART && edge.midpoint.z > 1e-6 - TOP &&
                when (val curve = edge.curve) {
                    is Circle -> abs(curve.radius - BOSS) < 1e-9
                    is Line -> abs(edge.startVertex.position.y + HALF) < 1e-9 && abs(edge.endVertex.position.y + HALF) < 1e-9
                    else -> false
                }
        }
        assertEquals(3, edges.size, "the boss end's half circle and its two straight sides: ${edges.map { it.midpoint }}")
        val rounded = Blends.fillet(part, edges, RADIUS, "round").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(rounded), "a sound solid")
        assertTrue(rounded.faces.any { it.surface is Torus }, "the half circle's round")
        assertEquals(
            2,
            rounded.faces.count {
                (it.surface as? Cylinder)?.radius?.let { r -> abs(r - RADIUS) < 1e-9 } == true
            },
            "the sides' rounds",
        )
        val round = solid(Solids.cylinder(PART, 2 * TOP, "inside", Frame(Vec3(0.0, 0.0, -TOP), Vec3.X, Vec3.Y)))
        val inside = solid(Booleans.intersect(round, slab()))
        assertNear(
            inside.properties.volume,
            solid(Booleans.intersect(rounded, inside)).properties.volume,
            relative = 1e-9,
            what = "the part within its round side:",
        )
        val taken = part.properties.volume - rounded.properties.volume
        val most = (1 - PI / 4) * RADIUS * RADIUS * (PI * BOSS + 4 * BOSS)
        assertTrue(taken > 0.0 && taken < most, "the rounds take the corners along the boss's end: $taken of at most $most")
    }

    private val part: Body = run {
        val slope = SLOPE * PI / 180
        val centre = Vec2(CENTRE_X, CENTRE_Z)
        val tangent = centre + Vec2(BOSS * sin(slope), -BOSS * cos(slope))
        val low = tangent + Vec2(-cos(slope), -sin(slope)) * REACH
        val top = Vec2(CENTRE_X, CENTRE_Z + BOSS)
        val outline = Profile(
            ProfileLoop.Path(
                tangent,
                listOf(
                    Segment.ArcTo(top, centre, true),
                    Segment.LineTo(Vec2(low.x, top.y)),
                    Segment.LineTo(low),
                    Segment.LineTo(tangent),
                ),
            ),
        )
        val boss = solid(Solids.extrude(outline, Frame(Vec3(0.0, HALF, 0.0), Vec3.X, Vec3.Z), 2 * HALF, "boss"))
        val round = solid(Solids.cylinder(PART, 4 * TOP, "part", Frame(Vec3(0.0, 0.0, -2 * TOP), Vec3.X, Vec3.Y)))
        solid(Booleans.intersect(solid(Booleans.union(round, boss)), slab()))
    }

    /** The part's height, its bottom at -[TOP] and its top at [TOP]. */
    private fun slab(): Body =
        solid(Solids.box(Vec3(4 * PART, 4 * PART, 2 * TOP), "slab", Frame(Vec3(-2 * PART, -2 * PART, -TOP), Vec3.X, Vec3.Y)))

    private fun solid(made: dittocad.kernel.diagnostics.Outcome<Body>): Body = made.orThrow()

    private companion object {
        /** The part's round side's radius, about the z axis. */
        const val PART = 25.0

        /** The part's half height. */
        const val TOP = 25.0

        /** The boss's half width along y, its ends square to y. */
        const val HALF = 15.0

        /** The boss's half circle, about an axis along y through x 25, z -15. */
        const val BOSS = 10.0
        const val CENTRE_X = 25.0
        const val CENTRE_Z = -15.0

        /** How many degrees the boss's lower side slopes down towards the part. */
        const val SLOPE = 3.0

        /** How far the boss's sides run back into the part. */
        const val REACH = 30.0

        const val RADIUS = 1.0
    }
}
