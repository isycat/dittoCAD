package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Where two faces meet is followed from their stops over each face as its surface's parameters hold it: the parameters
 * of points along every edge of it, a search each on a spline. A face meeting many faces of the other solid is seen so
 * once, not once for each face it meets: a tyre's B-spline faces, each meeting a few of its rim's, were seen seven times
 * each, nineteen of every twenty evaluations of the RC buggy's every rim against its tyre.
 */
class FaceSideWorkTest {
    @Test
    fun aFaceMeetingManyFacesOfTheOtherSolidIsSeenOverItsParametersOnce() {
        val prism = longWallPrism(LONG)
        // A block through the wall from inside the prism to past it: its four sides along the wall each meet it.
        val block = Solids.box(Vec3(2.0, 10.0, 6.0), "block", Frame(Vec3(1.0, 15.0, 2.0), Vec3.X, Vec3.Y)).orThrow()
        val before = BooleanWork.sides
        Booleans.intersect(prism, block).orThrow()
        val seen = BooleanWork.sides - before
        // The wall, and the four sides of the block that cross it, each seen once: the wall was seen for each side.
        assertTrue(seen in 1L..WALL_AND_SIDES, "faces seen over their parameters $seen times")
    }

    private companion object {
        const val LONG = 16
        const val WALL_AND_SIDES = 5L
    }
}
