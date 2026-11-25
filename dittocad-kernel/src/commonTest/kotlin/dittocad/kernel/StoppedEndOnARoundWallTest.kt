package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test

/**
 * A fillet that stops in a flat end across its section, one of its faces a round wall: the end is joined to the corner
 * along the wall's own section, an arc, not a straight line across it. And fillets of both kinds picked together, the
 * concave carried on round the convex. A boss of radius 10 on a plate has a slit cut
 * down into it from its top, the slit's floor above the plate. The edges along the floor's foot are filleted first;
 * each upright edge of the slit, between its flat wall and the boss's round one, then ends where the floor's fillet
 * leaves the wall, and its own fillet stops there square to it. The fillet was refused as one that "produced an
 * invalid solid: an edge lies 0.0192 mm off" the boss's wall, by as much as the wall bends over the end.
 */
class StoppedEndOnARoundWallTest {
    private fun slitBoss(width: Double): Body {
        val boss = Booleans.union(box(60.0, 60.0, 5.0), cylinder(BOSS, 15.0, Frame.WORLD.copy(origin = Vec3(30.0, 30.0, 5.0)))).orThrow()
        return Booleans.subtract(boss, box(40.0, width, 30.0, at = Vec3(10.0, 30.0 - width / 2, FLOOR))).orThrow()
    }

    /**
     * What a fillet of [SIZE] takes off the corner between a flat wall [half] from the boss's axis and the boss's round
     * wall, across the edge: the corner between the line and the boss's circle, less what lies within the fillet's
     * circle, which touches both. Summed round its outline, half of x dy − y dx: along the wall, round the boss, and
     * back round the fillet.
     */
    private fun cornerTaken(half: Double): Double {
        val across = sqrt((BOSS - SIZE) * (BOSS - SIZE) - (half + SIZE) * (half + SIZE))
        val (corner, onBoss) = asin(half / BOSS) to atan2(half + SIZE, across)
        val alongWall = -half * (sqrt(BOSS * BOSS - half * half) - across)
        val roundBoss = BOSS * BOSS * (onBoss - corner)
        val (from, to) = onBoss to -PI / 2
        val roundFillet = SIZE * SIZE * (to - from) + across * SIZE * (sin(to) - sin(from)) - (half + SIZE) * SIZE * (cos(to) - cos(from))
        return (alongWall + roundBoss + roundFillet) / 2
    }

    private fun besideWall(width: Double, y: Double) = abs(abs(y - 30.0) - width / 2) < 1e-6

    private fun footOf(slit: Body, width: Double): List<Edge> =
        slit.edges.filter { it.curve is Line && abs(it.midpoint.z - FLOOR) < 1e-6 && besideWall(width, it.midpoint.y) }

    private fun uprightsOf(body: Body, width: Double): List<Edge> = body.edges.filter { edge ->
        (edge.curve as? Line)?.let { abs(it.direction.z) > 0.9 } == true && besideWall(width, edge.midpoint.y)
    }

    /** Each of the four uprights' fillets runs from where the foot's fillet leaves the wall up to the boss's top. */
    private fun takenByUprights(width: Double) = 4 * cornerTaken(width / 2) * (TOP - FLOOR - SIZE)

    @Test
    fun aFilletStoppedAtAFilletAlongTheFootOfItsFlatWallEndsOnTheRoundWallAlongAnArc() {
        listOf(2.0, 6.0).forEach { width ->
            val slit = slitBoss(width)
            val footed = Blends.fillet(slit, footOf(slit, width), SIZE, "foot").orThrow()
            val before = checkedProperties(footed).volume
            val rounded = checkedProperties(Blends.fillet(footed, uprightsOf(footed, width), SIZE, "upright").orThrow()).volume
            assertNear(before - takenByUprights(width), rounded, what = "the slit $width wide, its uprights filleted after its foot:")
        }
    }

    /**
     * The foot and the uprights picked together, on the slit 6 wide: a convex fillet carried on round the foot's would
     * end where the foot's end runs on smoothly into the floor's rim, so [dittocad.kernel.blend.InTurn] rounds the
     * uprights first and carries the foot's concave fillet on round theirs, as one who rounds the uprights and then
     * picks the foot would. Where that fillet's contact on the floor meets the floor's rim it crosses the rim's circle
     * as far back along the floor's edge as on past its end, and ends on the floor, back along the edge. It was taken
     * past the end, off the floor, and refused, and the uprights were filleted as the foot's fillets leave them; before
     * that it was refused: "a convex and a concave blend on curved edges or of varying radius meeting at a corner".
     */
    @Test
    fun filletsOfBothKindsPickedTogetherAreMadeAsTheUprightsFirst() {
        val width = 6.0
        val slit = slitBoss(width)
        val together = checkedProperties(Blends.fillet(slit, footOf(slit, width) + uprightsOf(slit, width), SIZE, "both").orThrow()).volume
        val uprights = Blends.fillet(slit, uprightsOf(slit, width), SIZE, "upright").orThrow()
        val then = checkedProperties(Blends.fillet(uprights, footOf(uprights, width), SIZE, "foot", chain = true).orThrow()).volume
        assertNear(then, together, what = "the slit's foot and uprights filleted together:")
    }

    private companion object {
        const val BOSS = 10.0
        const val FLOOR = 8.0
        const val TOP = 20.0
        const val SIZE = 1.0
    }
}
