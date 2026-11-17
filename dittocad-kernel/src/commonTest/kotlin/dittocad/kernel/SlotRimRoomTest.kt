package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.test.Test

/**
 * Arcs of a round boss that a slot cuts across, filleted: the boss's wall is one face round both sides of the slot, and
 * the room a fillet has up the wall from an arc was measured to every edge of that face, the other side's arc too, level
 * with this one. Each was refused: "the radius is too large for these edges: it runs past 2 edges beside it", for a
 * radius of 1 on a boss of radius 10. The wall's room is now measured to the edges that come round the axis within the
 * arc's own span.
 */
class SlotRimRoomTest {
    private val slotted: Body by lazy {
        val boss = Booleans.union(box(60.0, 60.0, 5.0), cylinder(BOSS, 15.0, Frame.WORLD.copy(origin = Vec3(30.0, 30.0, 5.0)))).orThrow()
        Booleans.subtract(boss, box(40.0, WIDTH, 30.0, at = Vec3(10.0, 30.0 - WIDTH / 2, FLOOR))).orThrow()
    }

    /**
     * The arcs where the slot's floor meets the boss's wall, alone: each fillet runs between the slot's walls, which
     * cut it off square to the slot, not to the arc. What they take is the material within the radius of the floor and
     * the wall, between the slot's walls, that a ball rolling round the arc does not reach, integrated over a grid of
     * 4,000 by 4,000 by 400: 2.61736.
     */
    @Test
    fun theFloorsArcsOfASlottedBossAreFilleted() {
        val rim = slotted.edges.filter { it.curve is Circle && abs(it.midpoint.z - FLOOR) < 1e-6 }
        val filleted = Blends.fillet(slotted, rim, SIZE, "rim").orThrow()
        assertNear(
            2.61736,
            checkedProperties(slotted).volume - checkedProperties(filleted).volume,
            relative = 1e-3,
            what = "the rim's fillets take:",
        )
    }

    /**
     * The top's edges and the slot's upright edges together, three fillets at each top corner of the slot. Above 12,
     * clear of the floor, what they take is all the ball cannot reach: the material further than the radius from every
     * centre a ball inside it may have, integrated over grids of 400 by 400 by 80, 800 by 800 by 160 and 1,200 by
     * 1,200 by 240: 34.399, 34.560 and 34.515, within a grid's rounding of [OPENED]. The fillets take 34.570.
     */
    @Test
    fun theTopAndTheUprightEdgesOfASlottedBossAreFilletedTogether() {
        val top = slotted.edges.filter { abs(it.midpoint.z - TOP) < 1e-6 }
        val uprights = slotted.edges.filter { edge ->
            (edge.curve as? Line)?.let { abs(it.direction.z) > 0.9 } == true && abs(abs(edge.midpoint.y - 30.0) - WIDTH / 2) < 1e-6
        }
        val filleted = Blends.fillet(slotted, top + uprights, SIZE, "top").orThrow()
        val band = box(60.0, 60.0, 13.0, at = Vec3(0.0, 0.0, 12.0))
        val taken = checkedProperties(Booleans.intersect(slotted, band).orThrow()).volume -
            checkedProperties(Booleans.intersect(filleted, band).orThrow()).volume
        assertNear(OPENED, taken, relative = 3e-3, what = "the fillets take above 12:")
    }

    private companion object {
        const val BOSS = 10.0
        const val FLOOR = 8.0
        const val TOP = 20.0
        const val WIDTH = 6.0
        const val SIZE = 1.0
        const val OPENED = 34.53
    }
}
