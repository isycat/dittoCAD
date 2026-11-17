package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val BOSS = 15.0
private const val RING = 2.0
private const val PLATE = 10.0

/**
 * Report: the Wabeco drill holder's boss (Support pour chignole, Congé3.face4) moved in or out by 0.05 mm was refused,
 * its foot rounded by a ring that runs smoothly into it and into the plate it stands on; taking the ring off first
 * failed too, where the ring and the rounds of a slit through the boss meet. The ring is rolled again at its radius
 * between the boss's wall where it then lies and the plate, a torus round the same axis, in the one move.
 */
class BossRingOffsetTest {
    /** A plate with a boss of radius [BOSS] standing on it, its foot rounded [RING]. */
    private fun plate(): Body {
        val plate = Solids.box(Vec3(60.0, 60.0, PLATE), "plate").orThrow()
        val boss = Solids.cylinder(BOSS, 20.0, "boss", Frame(Vec3(30.0, 30.0, PLATE), Vec3.X, Vec3.Y)).orThrow()
        val joined = Booleans.union(plate, boss).orThrow()
        val foot = joined.edges.single { edge -> (edge.curve as? Circle)?.let { abs(it.frame.origin.z - PLATE) < 1e-9 } == true }
        return Blends.fillet(joined, listOf(foot), RING, "ring").orThrow()
    }

    @Test
    fun theBossMovedRollsItsFootRingAgainAtItsRadius() {
        val body = plate()
        val wall = body.faces.single { (it.surface as? Cylinder)?.radius == BOSS }.name
        val volume = MassProperties.of(body).volume
        listOf(0.5, -0.5, 0.05).forEach { by ->
            // Made in the one move, the ring left on: no fillet taken off and put back.
            val move = FaceMoves.moverOf(body, wall, sign(by), Tolerance.DEFAULT)(abs(by))
            val ring = Resurfacing(body, move, Tolerance.DEFAULT).result().faces.single { it.surface is Torus }.surface as Torus
            assertEquals(BOSS + by + RING, ring.major, 1e-9, "the boss moved $by: the ring round it")
            assertEquals(RING, ring.minor, 1e-9, "the boss moved $by: the ring's radius")
            val moved = Shells.moveFace(body, wall, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "the boss moved $by: the check")
            assertEquals(body.faces.map { it.name }.toSet(), moved.faces.map { it.name }.toSet(), "the boss moved $by: its faces")
            val back = Shells.moveFace(moved, wall, -by).orThrow()
            body.vertices.forEach { vertex ->
                val nearest = back.vertices.minOf { it.position.distanceTo(vertex.position) }
                assertTrue(nearest <= 1e-6, "the boss moved $by and back: a corner at ${vertex.position} is $nearest off")
            }
            assertEquals(volume, MassProperties.of(back).volume, 1e-6, "the boss moved $by and back: the volume")
        }
    }
}
