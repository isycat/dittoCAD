package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block with a groove turned round a boss, 3 deep and 14 wide, that ends either side at a flat wall. The groove's
 * corners along the wall are filleted at 0.7, and after them its ceiling and floor are rounded into its bottom at 0.5,
 * those rounds running on over the fillets at the wall. The fillet along the ceiling, taken off, takes the rounds laid
 * over it with it and lays them back: the ceiling meets the wall sharp, and the corner where the ceiling, the bottom
 * and the wall meet again lies past where the fillets left the bottom's edge with the ceiling ending.
 */
class GrooveEndRoundsRemovalTest {
    private fun built(rounded: Boolean): Body {
        val block = box(60.0, 40.0, 30.0, Vec3(-30.0, -30.0, -15.0), "block")
        val ring = Booleans.subtract(
            cylinder(OUTER, 2 * HALF, Frame(Vec3(0.0, 0.0, -HALF), Vec3.X, Vec3.Y), "ring"),
            cylinder(BOTTOM, 2 * HALF, Frame(Vec3(0.0, 0.0, -HALF), Vec3.X, Vec3.Y), "boss"),
        ).orThrow()
        // The groove ends at the wall on one side, and further round on the other, at a wall of its own left sharp.
        val ends = Booleans.union(
            box(50.0, 50.0 + WALL, 2 * HALF, Vec3(-50.0, -50.0, -HALF), "end"),
            box(50.0, 50.0 + FAR, 2 * HALF, Vec3(0.0, -50.0, -HALF), "farEnd"),
        ).orThrow()
        val groove = Booleans.intersect(ring, ends).orThrow()
        val grooved = Booleans.subtract(block, groove).orThrow()
        if (!rounded) return grooved
        val atWall = grooved.edges.filter { onWall(it) }
        val filleted = Blends.fillet(grooved, atWall, FILLET, "fillet").orThrow()
        // The rim of the ceiling and the bottom, run on over the fillets at either end: along the bottom's and on
        // between the two fillets, into the wall.
        val corners = listOf(-1.0, 1.0).map { side -> Vec3(side * sqrt(BOTTOM * BOTTOM - WALL * WALL), WALL, HALF) }
        val rims = filleted.edges.filter { edge ->
            val m = edge.midpoint
            val rim = abs(m.z - HALF) < 1e-6 && abs(hypot(m.x, m.y) - BOTTOM) < 1e-6 && m.y < WALL
            rim || corners.any { edge.bounds.center.distanceTo(it) < FILLET && abs(m.y - WALL) > 1e-6 && abs(m.z - HALF) > 1e-6 }
        }
        return Blends.fillet(filleted, rims, ROUND, "round").orThrow()
    }

    private fun onWall(edge: Edge): Boolean = listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint).all { at ->
        abs(at.y - WALL) < 1e-6 && abs(at.z) <= HALF + 1e-6 && abs(at.x) <= OUTER
    }

    @Test
    fun theCeilingsFilletComesOffFromUnderTheRounds() {
        val body = built(rounded = true)
        val ceiling = Rounds.withSwept(body).filter { abs(it.radius - FILLET) < 1e-9 }
            .first { round -> body.faceOfName(round.face)!!.bounds.let { it.max.x < 0.0 && it.min.z > 0.0 } }
        val made = Rounds.remove(body, setOf(ceiling.face)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertTrue(made.faces.none { it.name in ceiling.chain + ceiling.face }, "the fillet is gone")
        assertTrue(Rounds.withSwept(made).any { abs(it.radius - ROUND) < 1e-9 }, "the ceiling's round laid back")
        val sharp = made.edges.filter { edge -> edge.midpoint.let { abs(it.y - WALL) < 1e-6 && abs(it.z - HALF) < 1e-6 && it.x < -BOTTOM } }
        assertEquals(1, sharp.size, "the ceiling meets the wall sharp")
    }

    private companion object {
        const val OUTER = 40.0
        const val BOTTOM = 22.0
        const val HALF = 7.0
        const val WALL = -3.0
        const val FAR = -0.8
        const val FILLET = 0.7
        const val ROUND = 0.5
    }
}
