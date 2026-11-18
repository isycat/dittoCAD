package dittocad.kernel

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A top rim blended by more than the radius of the rounded uprights it runs round, on corners that are not square
 * (owner report 376). The blends ease down to the uprights' radius as they come to each corner
 * ([dittocad.kernel.blend.EasedCorner]); mitred, as they were, each fillet's cylinder touched the rounding of the
 * upright beside it at one point, where a crease between them started. Of the 351 such fillets a tenth of a
 * millimetre apart on a hexagon, a parallelogram and a triangle, 103 were refused, which ones turning on the last digits of their sizes ("curves through points where two surfaces touch
 * rather than cross are not built yet", "the cut across r ends inside it"), and no such body would move in under thin
 * walls. The sizes here are ones that were refused; the sweep ([MatrixSweep]) holds each body against its closed
 * form. Its size is its count of cases, which is held here; nothing is timed. Shells of these bodies under thin walls, which the mitred blends
 * let through, are not built yet over the eased corners' canals (owner report 638's open items): what they refuse is
 * said, and no shell is made wrong.
 */
class LargerRimTest {
    private fun swept(shape: String, radii: List<Double>, share: Double): MatrixSweep =
        MatrixSweep(shape, MatrixSweep.SHAPES.getValue(shape)).also { it.run(radii, listOf(share), { _, _ -> emptyList() }) }

    private fun holds(sweep: MatrixSweep) {
        assertEquals(emptyList(), sweep.table())
        assertEquals(CASES, sweep.tried, "the cases tried")
    }

    @Test
    fun aHexagonsLargerRimHoldsItsVolume() = holds(swept("hexagon", listOf(0.8, 2.4), 1.5))

    /** Twice the uprights' radius: the fillet's axis lies as deep as the far side of the upright's rounding. */
    @Test
    fun aHexagonsRimOfTwiceItsUprightsRadiusHoldsItsVolume() = holds(swept("hexagon", listOf(1.1, 1.9), 2.0))

    @Test
    fun aParallelogramsLargerRimHoldsItsVolume() = holds(swept("parallelogram", listOf(1.0, 3.4), 1.5))

    @Test
    fun aTrianglesLargerRimHoldsItsVolume() = holds(swept("triangle", listOf(1.6, 2.6), 1.5))

    private companion object {
        /** Two radii, each with its uprights, a fillet and a chamfer. */
        const val CASES = 6
    }
}
