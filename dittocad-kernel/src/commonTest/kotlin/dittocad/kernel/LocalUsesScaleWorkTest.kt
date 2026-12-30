package dittocad.kernel

import dittocad.kernel.blend.ChamferTrim
import dittocad.kernel.blend.LeanChamfer
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.curvedRim
import dittocad.kernel.blend.runningOut
import dittocad.kernel.blend.taperingFillet
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.localUses
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LocalUsesScaleWorkTest {
    private fun carriedWithUnrelated(primary: Body, unrelated: Int): Body {
        val template = box(4.0, 4.0, 4.0)
        val extra = (0 until unrelated).flatMap { i ->
            template.transformed(Transform.translation(Vec3(100.0 + 10.0 * i, 0.0, 0.0)))
                .renamed { FaceName("extra$i.${it.value}") }
                .faces
        }
        return carriedBody(Body(primary.faces + extra), emptyMap(), emptyList())
    }

    @Test
    fun localUsesMatchesUsesOfExactlyWithoutBuildingWholeBodyUsesMap() {
        val block = box(10.0, 10.0, 10.0)
        val body = carriedWithUnrelated(block, 25)
        val edge = block.edges.first()
        val local = body.localUses(edge)
        assertFalse(body.usesOfHeld.isInitialized(), "localUses must not initialize whole-body usesOf")
        assertEquals(body.usesOf.getValue(edge), local, "localUses matches usesOf exactly")
    }

    @Test
    fun blendHelpersSkipWholeBodyUsesOfAcrossTenAndThousandUnrelatedSolids() {
        val block = box(10.0, 10.0, 10.0)
        val edge = block.edges.first()

        fun measure(unrelated: Int): Long {
            val body = carriedWithUnrelated(block, unrelated)
            val reads0 = FaceReads.faces
            taperingFillet(body, edge, 0.5, "f", Tolerance.DEFAULT)
            curvedRim(body, listOf(edge), 0.5, "c", Tolerance.DEFAULT)
            LeanChamfer(body, listOf(edge), Section.Flat(0.5, 0.5), "l", Tolerance.DEFAULT).made()
            Section.Flat(0.5, 0.5).runningOut(body, listOf(edge), Tolerance.DEFAULT)
            ChamferTrim(body, edge, 0.5, Tolerance.DEFAULT).made("t")
            val reads = FaceReads.faces - reads0
            assertFalse(body.usesOfHeld.isInitialized(), "blend helpers must leave usesOfHeld uninitialized ($unrelated)")
            return reads
        }

        val small = measure(10)
        val large = measure(1_000)
        assertEquals(small, large, "blend helpers read identical faces across 10 and 1,000 unrelated solids ($small vs $large)")
    }
}
