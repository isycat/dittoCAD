package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Vec3
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A fillet on a step's outside corner, larger than the riser is high, is cut by its section swept along the edge. What
 * the section swept through the whole body holds of it is one lump, which the section over the lump's own reach would
 * cut alike: the body less the section is taken from the Boolean that showed what it held. Each such piece arranged
 * the body against the section twice, once to see what it held and once to cut it.
 */
class FilletPieceOneBooleanTest {
    @Test
    fun aSweptFilletPieceIsCutByTheBooleanThatShowedWhatItHolds() {
        val step = Booleans.subtract(box(20.0, 10.0, 10.0), box(20.0, 6.0, 4.0, at = Vec3(0.0, 4.0, 6.0))).orThrow()
        val edge = step.edges.minBy { it.midpoint.distanceTo(Vec3(10.0, 4.0, 10.0)) }
        val before = BooleanWork.runs
        val made = Blends.fillet(step, listOf(edge), SIZE, "f").orThrow()
        val runs = BooleanWork.runs - before
        // The ball rolls on the riser's top and over its foot's edge onto the tread: the section past the tread is cut off.
        val full = sqrt(SIZE * SIZE - (SIZE - RISER) * (SIZE - RISER))
        val below = { u: Double -> SIZE * u - (u * sqrt(SIZE * SIZE - u * u) + SIZE * SIZE * asin(u / SIZE)) / 2 }
        val taken = 20.0 * (below(full) - below(SIZE - RISER) + RISER * (SIZE - full))
        assertNear(STEP - taken, checkedProperties(made).volume, what = "the step filleted $SIZE:")
        assertTrue(runs <= RUNS, "the fillet ran $runs Booleans")
    }

    private companion object {
        const val SIZE = 5.0
        const val RISER = 4.0
        const val STEP = 1520.0

        // 4 when what the section held and the cut were each a Boolean of their own.
        const val RUNS = 2L
    }
}
