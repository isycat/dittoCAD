package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A plane at an angle about a line (format 116, owner report 614): through the line, turned from its reference by its angle. */
class PlaneAtAngleTest {
    private val part = Part().withParameter("tilt", "30 deg")
        .adding(
            "plane",
            ConstructionFeature(Datum.AtAngle(listOf(0.0, 0.0, 5.0), listOf(0.0, 0.0, 1.0), listOf(1.0, 0.0, 0.0), "tilt", "XZ plane")),
        ).first

    @Test
    fun itHoldsItsLineAndTurnsFromItsReferenceByItsAngleWhichTakesParameters() {
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        val frame = assertIs<DatumGeometry.Plane>(evaluation.datums[FeatureId("F1")]).frame
        val normal = frame.z.normalized()
        assertTrue(abs(normal dot Vec3.Z) < 1e-12, "the line along Z lies in it")
        assertTrue(abs(normal dot (frame.origin - Vec3(0.0, 0.0, 5.0))) < 1e-12, "through the line's point")
        // At 30 degrees from XZ, towards Z crossed with X, which is Y.
        assertTrue((frame.y - Vec3(cos(PI / 6), sin(PI / 6), 0.0)).length < 1e-12, "${frame.y}")
        assertEquals(setOf("tilt"), part.features.single().definition.namesRead(null))
    }

    @Test
    fun itIsSavedAndReadBack() {
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(part)))
        assertEquals(part.features.single().definition, read.parts.single().features.single().definition)
        assertTrue("\"at-angle\"" in DocumentFormat.encode(Document.of(part)))
    }
}
