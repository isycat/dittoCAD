package dittocad.kernel

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A top rim blended by more than the radius of the rounded uprights it runs round, on corners that are not square
 * (regression case 376). The blends ease down to the uprights' radius as they come to each corner
 * ([dittocad.kernel.blend.EasedCorner]); mitred, as they were, each fillet's cylinder touched the rounding of the
 * upright beside it at one point, where a crease between them started. Of the 351 such fillets a tenth of a
 * millimetre apart on a hexagon, a parallelogram and a triangle, 103 were refused, which ones turning on the last digits of their sizes ("curves through points where two surfaces touch
 * rather than cross are not built yet", "the cut across r ends inside it"), and no such body would move in under thin
 * walls. The sizes here are ones that were refused; the sweep ([MatrixSweep]) holds each body against its closed
 * form. Its size is its count of cases, which is held here; nothing is timed. Under walls thinner than the blend each
 * body shells closed and opened at the top, held against the closed forms of its hollow: the eased fillets' canals
 * and the eased chamfers' ruled bands move in, the chamfers' as B-splines drawn over their own parameters. Opened
 * through a side, held against a second route, the way out stays within the body moved in round it, out through that
 * side, so the wall under a chamfer's eased band keeps its thickness; a fillet's canal meets the way out where it
 * touches the side. Both were refused: the band is not flat, and the canal touching the side was traced.
 */
class LargerRimTest {
    private fun swept(shape: String, radii: List<Double>, share: Double): MatrixSweep =
        MatrixSweep(shape, MatrixSweep.SHAPES.getValue(shape)).also { it.run(radii, listOf(share), { _, _ -> emptyList() }) }

    private fun holds(sweep: MatrixSweep) {
        assertEquals(emptyList(), sweep.table())
        assertEquals(CASES, sweep.tried, "the cases tried")
    }

    @Test
    fun aHexagonsLargerRimHoldsItsVolume() = holds(swept("hexagon", listOf(0.8, 2.4), SHARE))

    /** Twice the uprights' radius: the fillet's axis lies as deep as the far side of the upright's rounding. */
    @Test
    fun aHexagonsRimOfTwiceItsUprightsRadiusHoldsItsVolume() = holds(swept("hexagon", listOf(1.1, 1.9), 2.0))

    @Test
    fun aParallelogramsLargerRimHoldsItsVolume() = holds(swept("parallelogram", listOf(1.0, 3.4), SHARE))

    @Test
    fun aTrianglesLargerRimHoldsItsVolume() = holds(swept("triangle", listOf(1.6, 2.6), SHARE))

    /** The smaller radius of each shape, its fillet and chamfer shelled closed and opened at the top. */
    @Test
    fun aHexagonsLargerRimShellsClosedAndOpenAtTheTop() = shells("hexagon", 0.8, true)

    @Test
    fun aParallelogramsLargerRimShellsClosedAndOpenAtTheTop() = shells("parallelogram", 1.0, true)

    @Test
    fun aTrianglesLargerRimShellsClosedAndOpenAtTheTop() = shells("triangle", 1.6, true)

    /** The same opened through a side, apart: each run on its own is held to the time any one test may take. */
    @Test
    fun aHexagonsLargerRimShellsOpenThroughASide() = shells("hexagon", 0.8, false)

    @Test
    fun aParallelogramsLargerRimShellsOpenThroughASide() = shells("parallelogram", 1.0, false)

    @Test
    fun aTrianglesLargerRimShellsOpenThroughASide() = shells("triangle", 1.6, false)

    private fun shells(shape: String, radius: Double, closedAndTop: Boolean) {
        val sweep = MatrixSweep(shape, MatrixSweep.SHAPES.getValue(shape))
        val side = if (closedAndTop) null else "p.side1"
        sweep.run(listOf(radius), listOf(SHARE), { _, size -> listOf(size * THIN) }, side, closedAndTop)
        assertEquals(emptyList(), sweep.table(), shape)
        assertEquals(if (closedAndTop) CLOSED_AND_TOP else THROUGH_A_SIDE, sweep.tried, "$shape: the cases tried")
    }

    private companion object {
        /** Two radii, each with its uprights, a fillet and a chamfer. */
        const val CASES = 6

        const val SHARE = 1.5

        /** Walls this share of the blend's size leave a blend in the hollow, still larger than what is left of the uprights. */
        const val THIN = 0.4

        /** One radius: its uprights, a fillet and a chamfer, each blend's body shelled closed and opened at the top. */
        const val CLOSED_AND_TOP = 7

        /** The same bodies, each blend's shelled open through a side. */
        const val THROUGH_A_SIDE = 5
    }
}
