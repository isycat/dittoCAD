package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.ChamferMoves
import dittocad.kernel.construct.ChamferReads
import dittocad.kernel.construct.Chamfers
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A file's chamfers are read with its blends as it opens, and each part that holds the solid then asks each chamfer's
 * face again on its own copy, the faces renamed into the part: every face was read a second time.
 */
class ChamferReadOnceTest {
    @Test
    fun aFaceOfABodyReadWholeIsNotReadAgainOnItOrItsRenamedCopy() {
        val block = box(40.0, 30.0, 20.0)
        val cut = Blends.chamfer(block, block.edges.take(4), 2.0, "c").orThrow()
        val cuts = Chamfers.of(cut).flatten()
        val named = cut.renamed { FaceName("part/" + it.value) }
        val before = ChamferReads.faces
        val again = cuts.map { ChamferMoves.chamferOf(cut, it.faces.first()) }
        val renamed = cuts.map { ChamferMoves.chamferOf(named, FaceName("part/" + it.faces.first().value)) }
        assertEquals(0, ChamferReads.faces - before, "the faces read again")
        assertEquals(4, cuts.size, "every edge's chamfer is read")
        assertEquals(cuts.map { it.distances }, again.map { it?.distances }, "each face the chamfer it read as")
        assertEquals(
            cuts.map { chamfer -> (chamfer.first + chamfer.second).map { "part/" + it.value }.toSet() },
            renamed.map { chamfer -> chamfer?.let { (it.first + it.second).map { name -> name.value }.toSet() } },
            "each chamfer's sides by their new names",
        )
    }
}
