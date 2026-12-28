package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

class CutAcrossRimTest {
    private val plate = box(40.0, 40.0, 20.0)
    private val top = FaceName("box.top")
    private val sides = (0..3).map { FaceName("box.side$it") }

    private fun rim(body: Body) = sides.flatMap { Blends.edgesBetween(body, it, top) }

    private fun rounded(body: Body): Body = Blends.filletEach(body, rim(body).associateWith { 2.0 }, "round").orThrow()

    private fun separateRounds(): Body = sides.foldIndexed(plate) { index, body, side ->
        Blends.filletMade(body, Blends.edgesBetween(body, side, top), 2.0, "round$index").orThrow()
    }

    private fun corners(body: Body) {
        assertEquals(emptyList(), BodyCheck.findings(body))
        assertEquals(emptyList(), rim(body), "the plate's top and outer walls no longer meet")
        val fillets = body.faces.filter { (it.surface as? Cylinder)?.radius == 2.0 }.toSet()
        val joins = fillets.flatMap { face -> body.facesBeside(face).filter { it in fillets }.map { setOf(face, it) } }.toSet()
        assertEquals(4, joins.size, "the four pairs of cylinders meet")
    }

    private fun notched(tool: Body, pieces: Int = 5): Double {
        val cut = Booleans.subtract(plate, tool).orThrow()
        assertEquals(pieces, rim(cut).size)
        val cutFirst = rounded(cut)
        val cutLast = Booleans.subtract(separateRounds(), tool).orThrow()
        corners(cutFirst)
        corners(cutLast)
        assertNear(cutLast.properties.volume, cutFirst.properties.volume)
        return cutFirst.properties.volume
    }

    private fun slot(depth: Double, sidesCut: Int) {
        val volume = notched(box(10.0, depth + 5.0, 30.0, Vec3(15.0, -5.0, -5.0), "tool"), sides.size + sidesCut)
        val stock = (40.0 * 40.0 - 10.0 * minOf(depth, 40.0)) * 20.0
        val corner = 8.0 * (5.0 / 3.0 - PI / 2.0)
        assertNear(stock - (4 * 40.0 - 10.0 * sidesCut) * (4 - PI) + 4 * corner, volume)
    }

    @Test
    fun aBlockSplitsOneRoundInTwoAndLeavesTheFourCorners() = slot(5.0, 1)

    @Test
    fun aSlotCutsTwoSeparateFilletsAndLeavesBothPiecesRounded() = slot(45.0, 2)

    @Test
    fun aHoleSplitsOneRoundInTwoAndLeavesTheFourCorners() {
        notched(cylinder(5.0, 30.0, Frame(Vec3(20.0, 0.0, -5.0), Vec3.X, Vec3.Y), "tool"))
    }
}
