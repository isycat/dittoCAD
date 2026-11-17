package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test

/**
 * The top edges of a round boss with a slot cut across it, filleted: round the boss's rim the fillet is a torus, along
 * the slot's lips a cylinder, of the same radius, and they meet in a mitre at each corner, the slot's upright edges left
 * sharp. Their spines cross there, so both are tangent to the one ball about that point: the surfaces touch where they
 * meet the top and again a ball's width below it. The second touch lies past the region the mitre is sought in, and a
 * walk that came near it there took ever shorter steps until it was lost: "curves through points where two surfaces
 * touch rather than cross are not built yet".
 */
class SlotTopFilletTest {
    @Test
    fun theTopOfASlottedBossIsFilletedWithAMitreAtEachCornerOfTheSlot() {
        val boss = Booleans.union(box(60.0, 60.0, 5.0), cylinder(BOSS, 15.0, Frame.WORLD.copy(origin = Vec3(30.0, 30.0, 5.0)))).orThrow()
        val slotted = Booleans.subtract(boss, box(40.0, WIDTH, 30.0, at = Vec3(10.0, 30.0 - WIDTH / 2, 8.0))).orThrow()
        val top = slotted.edges.filter { abs(it.midpoint.z - TOP) < 1e-6 }
        val filleted = Blends.fillet(slotted, top, SIZE, "top").orThrow()
        assertNear(
            REMOVED,
            checkedProperties(slotted).volume - checkedProperties(filleted).volume,
            relative = 1e-3,
            what = "the volume the fillets take off the slotted boss's top:",
        )
    }

    private companion object {
        const val BOSS = 10.0
        const val TOP = 20.0
        const val WIDTH = 6.0
        const val SIZE = 1.0

        /**
         * What the fillets take: the material within a fillet's width of the top and the rim, or the top and a lip, that
         * the ball rolling there does not reach, integrated over a grid of 4,000 by 4,000 by 300 (18.2761 to 18.2798 as
         * the grid was refined from 3,000 by 3,000 by 200).
         */
        const val REMOVED = 18.278
    }
}
