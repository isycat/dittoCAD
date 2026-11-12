package dittocad.kernel

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A small part of the size sweep ([MatrixSweep]) in the normal run: a block and a triangle's prism, uprights of 1.2 and
 * 3.8 mm, the rim blended by a quarter of that and by all of it, and every shell of each. The sizes are ones that were
 * refused or came out wrong before owner reports 375 and 376: 1.2 mm with a chamfer of 0.3 would not move in (a
 * plane's touching line on a cone placed by an arc cosine), and the equal sizes are the rim blends that failed at a
 * third of all sizes. Its size is its count of cases, which is held here; nothing is timed.
 */
class MatrixSubsetTest {
    private fun swept(shape: String): MatrixSweep = MatrixSweep(shape, MatrixSweep.SHAPES.getValue(shape)).also {
        it.run(listOf(1.2, 3.8), listOf(0.25, 1.0), MatrixSweep::walls)
    }

    @Test
    fun aBlocksBlendsAndShellsBuildAndHoldTheirVolumes() {
        val sweep = swept("block")
        assertEquals(emptyList(), sweep.table())
        assertEquals(CASES, sweep.tried, "the cases tried")
    }

    /**
     * The same on a triangle, whose sharpest corner leaves least room: under walls of 4.5 mm round uprights and a
     * chamfer of 3.8 mm the walls' inner faces under the three chamfers meet below the top, and a shell opened there
     * says so rather than come out closed.
     */
    @Test
    fun aTrianglesBlendsAndShellsBuildAndHoldTheirVolumes() {
        val sweep = swept("triangle")
        val refused = "refused 1 | rim chamfer, shell open top | walls this thick leave nothing behind <face> to open it into | " +
            "e.g. triangle r=3.8 rim chamfer=3.8 t=4.5"
        assertEquals(listOf(refused), sweep.table())
        assertEquals(CASES, sweep.tried, "the cases tried")
    }

    /**
     * A block's rim blended by half as much again as its uprights' radius: the straight blends mitre past the corners,
     * and each level under the top is the sharp outline moved in, cut to the rounded column (the sweep's closed form).
     */
    @Test
    fun aBlocksRimBlendedByMoreThanItsUprightsRadiusHoldsItsVolume() {
        val sweep = MatrixSweep("block", MatrixSweep.SHAPES.getValue("block"))
        sweep.run(listOf(1.2, 3.8), listOf(1.5), { _, _ -> emptyList() })
        assertEquals(emptyList(), sweep.table())
        assertEquals(6, sweep.tried, "the cases tried: two radii, each with its uprights, a fillet and a chamfer")
        assertEquals(6, sweep.compared, "each held against its closed form")
    }

    private companion object {
        /** Two radii, each with its uprights, and four rim blends with their thirteen or ten shells. */
        const val CASES = 94
    }
}
