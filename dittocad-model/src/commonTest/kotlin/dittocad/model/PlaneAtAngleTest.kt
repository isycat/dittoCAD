package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.unlinkingSnap
import dittocad.model.evaluation.DatumGeometry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A plane at an angle about a line (format 116, regression case 614): through the line, turned from its reference by its angle. */
class PlaneAtAngleTest {
    private val pick = ConstructionPick.AtAngle(listOf(0.0, 0.0, 5.0), listOf(0.0, 0.0, 1.0), listOf(1.0, 0.0, 0.0), "tilt")
    private val document = Part().withParameter("tilt", "30 deg").constructing(pick)

    @Test
    fun itHoldsItsLineAndTurnsFromItsReferenceByItsAngleWhichTakesParameters() {
        val evaluation = document.evaluated()
        assertEquals(emptyList(), evaluation.problems)
        val frame = assertIs<DatumGeometry.Plane>(evaluation.datums[FeatureId("F1")]).frame
        val normal = frame.z.normalized()
        assertTrue(abs(normal dot Vec3.Z) < 1e-12, "the line along Z lies in it")
        assertTrue(abs(normal dot (frame.origin - Vec3(0.0, 0.0, 5.0))) < 1e-12, "through the line's point")
        // At 30 degrees from XZ, towards Z crossed with X, which is Y.
        assertTrue((frame.y - Vec3(cos(PI / 6), sin(PI / 6), 0.0)).length < 1e-12, "${frame.y}")
        val made = assertIs<ConstructionFeature>(document.parts.single().features.single().definition)
        assertEquals("tilt", assertIs<Datum.Plane>(made.datum).angle, "the angle typed is the plane's own")
        val link = document.snapLinks.single { it.to is Anchor.Turned }
        assertEquals("", link.offset, "its link names only what the angle is measured from")
        assertEquals(setOf("tilt"), made.namesRead(null))
        val loose = document.unlinkingSnap(link).parts.single().features.single().definition
        assertEquals("", assertIs<Datum.Plane>(assertIs<ConstructionFeature>(loose).datum).angle, "unlinked, it is measured from nothing")
        val changed = document.updatingPart(document.parts.single().id) { it.withParameter("tilt", "90 deg") }
        val turned = assertIs<DatumGeometry.Plane>(changed.evaluated().datums[FeatureId("F1")]).frame
        assertTrue((turned.y - Vec3.Y).length < 1e-9)
    }

    @Test
    fun itIsSavedAndReadBack() {
        val read = DocumentFormat.decode(jsonOf(document))
        assertEquals(document, read)
        assertTrue("\"at-angle\"" !in jsonOf(document))
    }
}
