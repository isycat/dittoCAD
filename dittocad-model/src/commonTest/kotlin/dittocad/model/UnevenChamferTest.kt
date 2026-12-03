package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A chamfer stores two distances: the first along a named face, the second along the other; a file before has them equal. */
class UnevenChamferTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first
    private val top = FaceReference("F1.top")
    private val side = FaceReference("F1.side0")
    private val edge = EdgeReference(side, top)

    private fun chamfered(blend: BlendFeature) = block.adding("bevel", blend).first

    private fun volume(part: Part): Double {
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        val body = evaluation.solids.getValue(BodyId("F1"))
        assertEquals(emptyList(), BodyCheck.findings(body))
        return MassProperties.of(body).volume
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * expected, "$what: expected $expected, got $actual")

    @Test
    fun aChamferTakesItsFirstDistanceAlongTheNamedFaceAndItsSecondAlongTheOther() {
        val first = BlendFeature(listOf(edge), "3 mm", BlendShape.CHAMFER, second = "2 mm", along = top)
        assertNear(32000.0 - 3.0 * 2.0 / 2 * 40.0, volume(chamfered(first)), "3 mm along the top, 2 mm down the side")
        val swapped = BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER, second = "3 mm", along = side)
        assertNear(volume(chamfered(first)), volume(chamfered(swapped)), "the same cut named from the side")
    }

    @Test
    fun aChamferWithNoSecondDistanceHasBothTheSame() {
        val even = BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER)
        assertEquals(even.size, even.secondAt(null))
        assertNear(32000.0 - 2.0 * 2.0 / 2 * 40.0, volume(chamfered(even)), "2 mm both ways")
        val same = even.copy(second = "2 mm", along = top)
        assertNear(volume(chamfered(even)), volume(chamfered(same)), "a second equal to the first")
    }

    @Test
    fun theSecondDistanceReadsAParameter() {
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")
        val part = Part().withParameter("lip", "3 mm").adding("block", block).first
        val made = part.adding("bevel", BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER, second = "lip", along = top)).first
        assertNear(32000.0 - 2.0 * 3.0 / 2 * 40.0, volume(made), "2 mm along the top, lip down the side")
    }

    @Test
    fun theTwoDistancesAreSavedAndReadBack() {
        val blend = BlendFeature(listOf(edge), "3 mm", BlendShape.CHAMFER, second = "2 mm", along = top)
        val document = Document.of(chamfered(blend))
        val read = DocumentFormat.decode(DocumentFormat.encode(document))
        assertEquals(blend, read.parts.single().features.last().definition)
    }

    @Test
    fun aChamferSavedBeforeTheSecondDistanceOpensWithBothTheSame() {
        val written = DocumentFormat.encode(Document.of(chamfered(BlendFeature(listOf(edge), "2 mm", BlendShape.CHAMFER))))
        assertTrue("\"second\": \"2 mm\"" !in written && "\"along\"" !in written, "a chamfer of one distance writes no second")
        val old = DocumentFormat.decode(written.replace("\"version\": ${Document.VERSION}", "\"version\": ${Document.VERSION - 1}"))
        val blend = old.parts.single().features.last().definition as BlendFeature
        assertEquals(blend.size, blend.secondAt(null))
        assertNear(32000.0 - 2.0 * 2.0 / 2 * 40.0, volume(old.parts.single()), "the old chamfer builds as it did")
    }
}
