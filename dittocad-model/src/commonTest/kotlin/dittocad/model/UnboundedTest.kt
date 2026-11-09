package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Extent
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The owner's report 27: rays, planes through three points, and extrusions up to slanted planes and to faces. */
class UnboundedTest {
    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part)

    private fun block(extent: Extent) = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("20 mm", "10 mm"), "5 mm", extent = extent)

    private fun volumeOf(evaluation: Evaluation, feature: String) = MassProperties.of(evaluation.bodies.getValue(BodyId(feature))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    /** The plane through (0, 0, 10), (20, 0, 15) and (0, 10, 10): z = 10 + x / 4, rising along x. */
    private val slanted = Datum.ThroughPoints(
        listOf(listOf("0 mm", "0 mm", "10 mm"), listOf("20 mm", "0 mm", "15 mm"), listOf("0 mm", "10 mm", "10 mm")),
    )

    @Test
    fun aLineCanRunOneWayFromItsPointAsARay() {
        val part = Part()
            .adding("along", FeatureDefinition.Construction(Datum.Line(Axis.X, runs = Direction.ALONG))).first
            .adding("against", FeatureDefinition.Construction(Datum.Line(Axis.Y, runs = Direction.AGAINST))).first
            .adding("both", FeatureDefinition.Construction(Datum.Line(Axis.Z))).first
        val datums = evaluate(part).datums
        assertEquals(DatumGeometry.Line(Vec3.ZERO, Vec3.X, ray = true), datums[FeatureId("F1")])
        assertEquals(DatumGeometry.Line(Vec3.ZERO, -Vec3.Y, ray = true), datums[FeatureId("F2")])
        assertEquals(DatumGeometry.Line(Vec3.ZERO, Vec3.Z), datums[FeatureId("F3")])
    }

    @Test
    fun threePointsFixAPlaneAndThreeInALineAreAProblem() {
        val (part, plane) = Part().adding("slant", FeatureDefinition.Construction(slanted))
        val frame = assertIs<DatumGeometry.Plane>(evaluate(part).datums[plane]).frame
        assertEquals(Vec3(0.0, 0.0, 10.0), frame.origin)
        assertTrue(((frame.z - Vec3(-1.0, 0.0, 4.0).normalized()).length) < 1e-12, "the normal: ${frame.z}")
        val inLine = Datum.ThroughPoints(
            listOf(listOf("0 mm", "0 mm", "0 mm"), listOf("1 mm", "1 mm", "1 mm"), listOf("2 mm", "2 mm", "2 mm")),
        )
        val (flat, line) = Part().adding("line", FeatureDefinition.Construction(inLine))
        val problem = assertIs<FeatureOutcome.Failed>(evaluate(flat).outcomes[line]).problem
        assertTrue("one line" in problem.message, problem.message)
    }

    /** A 20 × 10 block run up to z = 10 + x / 4: its height grows along x, so it holds 10 × (10 × 20 + 20² / 8). */
    @Test
    fun anExtrusionUpToASlantedPlaneEndsWhereThePlaneCutsIt() {
        val (withPlane, plane) = Part().adding("slant", FeatureDefinition.Construction(slanted))
        val (part, block) = withPlane.adding("block", block(Extent.UpTo(plane)))
        val evaluation = evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        assertNear(10.0 * (10.0 * 20.0 + 20.0 * 20.0 / 8.0), volumeOf(evaluation, block.value), "the block under the slant")
        assertNear(15.0, evaluation.bodies.getValue(BodyId(block.value)).bounds.max.z, "its highest corner")
        val low = Datum.ThroughPoints(
            listOf(listOf("0 mm", "0 mm", "-5 mm"), listOf("20 mm", "0 mm", "5 mm"), listOf("0 mm", "10 mm", "-5 mm")),
        )
        val (crossing, through) = Part().adding("through", FeatureDefinition.Construction(low))
        val (cut, crossed) = crossing.adding("block", block(Extent.UpTo(through)))
        val problem = assertIs<FeatureOutcome.Failed>(evaluate(cut).outcomes[crossed]).problem
        assertTrue("passes through" in problem.message, problem.message)
    }

    /** A block run up to the underside of a plate 20 mm up holds 20 × 10 × 20; while the plate is gone it waits. */
    @Test
    fun anExtrusionUpToAFaceEndsOnItAndWaitsWhileItIsNotThere() {
        val plate = FeatureDefinition.Extrude(
            ProfileDefinition.Rectangle("40 mm", "30 mm"),
            "5 mm",
            origin = listOf("-10 mm", "-10 mm", "20 mm"),
        )
        val (withPlate, platform) = Part().adding("plate", plate)
        val (part, block) = withPlate.adding("block", block(Extent.UpToFace(FaceLink(BodyId(platform.value), "F1.bottom"))))
        val evaluation = evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        assertNear(20.0 * 10.0 * 20.0, volumeOf(evaluation, block.value), "up to the plate")
        val gone = evaluate(part.updating(platform) { it.copy(suppressed = true) })
        val problem = assertIs<FeatureOutcome.Failed>(gone.outcomes[block]).problem
        assertTrue("not there now" in problem.message, problem.message)
    }

    @Test
    fun raysPlanesThroughPointsAndExtentsUpToFacesAreSavedAsWritten() {
        val part = Part()
            .adding("ray", FeatureDefinition.Construction(Datum.Line(Axis.X, runs = Direction.AGAINST))).first
            .adding("slant", FeatureDefinition.Construction(slanted)).first
            .adding("block", block(Extent.UpToFace(FaceLink(BodyId("F9"), "F9.top")))).first
        val document = Document.of(part)
        assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(document)))
    }
}
