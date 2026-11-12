package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Construction planes and lines without bounds, sketches drawn on them and extrusions run up to them. */
class ConstructionTest {
    private val plane = FeatureId("F1")

    /** A construction plane parallel to XY at height `h`, a line along X through (0, 10, 0), and a parameter h = 15 mm. */
    private val planes = Part()
        .withParameter("h", "15 mm")
        .adding("deck", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "h")))).first
        .adding("rail", ConstructionFeature(Datum.Line(Axis.X, listOf("0 mm", "10 mm", "0 mm")))).first

    private fun block(extent: Extent, plane: SketchPlane = SketchPlane.XY) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "5 mm", plane = plane, extent = extent)

    private fun evaluate(document: Part): Evaluation = Evaluator().evaluate(document).also {
        assertEquals(emptyList(), it.problems)
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aPointIsPlacedWhereItsExpressionsPutItAndIsSavedAndReadBack() {
        val part = planes.adding("mark", ConstructionFeature(Datum.Point(listOf("1 mm", "h", "2 mm")))).first
        val evaluation = evaluate(part)
        assertEquals(DatumGeometry.Point(Vec3(1.0, 15.0, 2.0)), evaluation.datums[FeatureId("F3")])
        assertTrue(evaluation.bodies.isEmpty(), "a point makes no body")
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(part)))
        assertEquals(part, read.parts.single(), "saved and read back as it was")
        assertTrue(Document.VERSION >= 31, "points came in version 31, and the files that hold them say so")
    }

    @Test
    fun aPlaneAndALineArePlacedWithoutBoundsWhereTheirExpressionsPutThem() {
        val evaluation = evaluate(planes)
        val deck = assertIs<DatumGeometry.Plane>(evaluation.datums[plane])
        assertEquals(Vec3(0.0, 0.0, 15.0), deck.frame.origin)
        assertEquals(Vec3.Z, deck.frame.z)
        assertEquals(DatumGeometry.Line(Vec3(0.0, 10.0, 0.0), Vec3.X), evaluation.datums[FeatureId("F2")])
        assertIs<FeatureOutcome.Done>(evaluation.outcomes[plane])
        assertTrue(evaluation.bodies.isEmpty(), "construction geometry makes no body")
    }

    @Test
    fun anExtrusionUpToAPlaneEndsOnItAndFollowsItWhenItMoves() {
        val (document, raised) = planes.adding("block", block(Extent.UpTo(plane)))
        val evaluator = Evaluator()
        val evaluation = evaluator.evaluate(document)
        assertEquals(emptyList(), evaluation.problems)
        assertNear(20.0 * 10.0 * 15.0, MassProperties.of(evaluation.bodies.getValue(BodyId(raised.value))).volume, "up to 15 mm")
        val moved = evaluator.evaluate(document.withParameter("h", "-8 mm"))
        assertEquals(emptyList(), moved.problems)
        val body = moved.bodies.getValue(BodyId(raised.value))
        assertNear(20.0 * 10.0 * 8.0, MassProperties.of(body).volume, "down to the plane below, 8 mm")
        assertNear(-8.0, body.bounds.min.z, "the block runs down to the plane")
    }

    @Test
    fun aSketchDrawnOnAPlaneSweepsFromIt() {
        val (sketched, centre) = SketchDefinition(on = plane).addingPoint(5.0, 5.0)
        val circle = sketched.addingCurve { SketchCurve.Circle(it, centre, 3.0) }.first
        val (withSketch, sketch) = planes.adding("ring", SketchFeature(circle))
        val document = withSketch.adding("post", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "4 mm")).first
        val evaluation = evaluate(document)
        val post = evaluation.bodies.values.single()
        assertNear(PI * 9.0 * 4.0, MassProperties.of(post).volume, "the post")
        assertNear(15.0, post.bounds.min.z, "it stands on the plane")
    }

    @Test
    fun aPlaneThatRunsAlongsideTheProfileOrThroughItOrIsGoneIsAProblem() {
        val alongside = planes.adding("block", block(Extent.UpTo(plane), plane = SketchPlane.XZ))
        val through = planes.withParameter("h", "0 mm").adding("block", block(Extent.UpTo(plane)))
        val gone = planes.updating(plane) { it.copy(suppressed = true) }.adding("block", block(Extent.UpTo(plane)))
        listOf(alongside to "runs alongside", through to "passes through", gone to "is not there").forEach { (case, said) ->
            val (document, block) = case
            val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(document).outcomes[block]).problem
            assertTrue(said in problem.message, problem.message)
        }
    }

    @Test
    fun aPlaneWhoseSizeHasNoValueIsAProblemOfItsOwn() {
        val document = planes.withParameter("h", "1 mm / 0")
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(document).outcomes[plane]).problem
        assertTrue("origin z" in problem.message, problem.message)
    }

    @Test
    fun constructionGeometryAndWhatUsesItAreSavedAsWritten() {
        val document = planes.adding("block", block(Extent.UpTo(plane))).first
        val text = DocumentFormat.encode(Document.of(document))
        assertTrue("\"kind\": \"construction\"" in text && "\"kind\": \"up-to\"" in text, text)
        assertEquals(document, DocumentFormat.decode(text).parts.single())
    }
}
