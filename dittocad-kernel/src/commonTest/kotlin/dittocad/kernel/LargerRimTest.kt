package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A top rim blended by more than the radius of the rounded uprights it runs round, on corners that are not square
 * (owner report 376). The straight blends run on past each corner and mitre, and each fillet's cylinder touches the
 * rounding of the upright beside it at one point of the side they both touch, where the crease between them starts.
 * Of the 351 such fillets a tenth of a millimetre apart on a hexagon, a parallelogram and a triangle, 103 were
 * refused, which ones turning on the last digits of their sizes ("curves through points where two surfaces touch
 * rather than cross are not built yet", "the cut across r ends inside it"), and no such body would move in under thin
 * walls. The sizes here are ones that were refused; the sweep ([MatrixSweep]) holds each body against its closed form,
 * and each shell under walls thinner than the blend against its own or a second route. Its size is its count of
 * cases, which is held here; nothing is timed.
 */
class LargerRimTest {
    private fun swept(shape: String, radii: List<Double>, share: Double): MatrixSweep =
        MatrixSweep(shape, MatrixSweep.SHAPES.getValue(shape)).also { it.run(radii, listOf(share), { _, size -> listOf(size * THIN) }) }

    private fun holds(sweep: MatrixSweep) {
        assertEquals(emptyList(), sweep.table())
        assertEquals(CASES, sweep.tried, "the cases tried")
    }

    @Test
    fun aHexagonsLargerRimAndItsThinShellsHoldTheirVolumes() = holds(swept("hexagon", listOf(0.8, 2.4), 1.5))

    /** Twice the uprights' radius: the fillet's axis lies as deep as the far side of the upright's rounding. */
    @Test
    fun aHexagonsRimOfTwiceItsUprightsRadiusHoldsItsVolume() = holds(swept("hexagon", listOf(1.1, 1.9), 2.0))

    @Test
    fun aParallelogramsLargerRimAndItsThinShellsHoldTheirVolumes() = holds(swept("parallelogram", listOf(1.0, 3.4), 1.5))

    @Test
    fun aTrianglesLargerRimAndItsThinShellsHoldTheirVolumes() = holds(swept("triangle", listOf(1.6, 2.6), 1.5))

    /**
     * The same fillet by a second route that shares none of the first's cuts: the prism with sharp uprights takes the
     * rim's fillet, whose straight runs mitre at its corners, and the rounded column cuts that body to itself. The two
     * agree on each shape, at sizes the first route refused.
     */
    @Test
    fun aLargerRimFilletIsTheSharpPrismsFilletCutToTheRoundedColumn() {
        val cases = listOf("hexagon" to 0.6, "hexagon" to 1.1, "parallelogram" to 0.4, "parallelogram" to 2.6) +
            listOf("triangle" to 1.4, "triangle" to 4.0)
        cases.forEach { (shape, r) ->
            val prism = Solids.extrude(Profile.polygon(MatrixSweep.SHAPES.getValue(shape)), Frame.WORLD, MatrixSweep.HEIGHT, "p").orThrow()
            val uprights = prism.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
            val column = Blends.fillet(prism, uprights, r, "u").orThrow()
            val size = if (r == 1.1) 2 * r else 1.5 * r
            val first = Blends.fillet(column, column.faceNamed(FaceName("p.top"))!!.edges, size, "r").orThrow()
            val sharp = Blends.fillet(prism, prism.faceNamed(FaceName("p.top"))!!.edges, size, "r").orThrow()
            val second = Booleans.intersect(column, sharp).orThrow()
            assertNear(checkedProperties(second).volume, checkedProperties(first).volume, what = "$shape, uprights $r, rim $size")
        }
        assertEquals(ROUTES, cases.size, "the bodies made both ways")
    }

    private companion object {
        /** Walls this share of the blend's size leave a blend in the hollow, still larger than what is left of the uprights. */
        const val THIN = 0.4

        /** Two radii, each with its uprights, a fillet and a chamfer, and each of those shelled closed, opened at the top and through a side. */
        const val CASES = 18
        const val ROUTES = 6
    }
}
