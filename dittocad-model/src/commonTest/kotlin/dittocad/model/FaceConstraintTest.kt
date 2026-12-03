package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.alone
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.Upgrades
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A face held to another, parallel, at a distance or in its plane, as a feature that holds through every change before it. */
class FaceConstraintTest {
    private val top = FaceReference("F1.top")
    private val bottom = FaceReference("F1.bottom")

    // A 40 x 30 block from the origin, 20 tall.
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volume(evaluation: Evaluation, body: String = "F1") = MassProperties.of(evaluation.solids.getValue(BodyId(body))).volume

    private fun plane(evaluation: Evaluation, face: String, body: String = "F1") =
        evaluation.solids.getValue(BodyId(body)).faces.single { it.name.value == face }.surface as Plane

    @Test
    fun aDistanceHeldFromTheBottomHoldsThroughAChangedHeight() {
        val held = block.adding("height", FaceConstraintFeature(bottom, top, FaceConstraintKind.DISTANCE, "35 mm")).first
        assertEquals(40.0 * 30.0 * 35.0, volume(evaluate(held)), 1e-6)
        val taller = held.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "50 mm")) }
        assertEquals(40.0 * 30.0 * 35.0, volume(evaluate(taller)), 1e-6, "made again, the top held 35 from the bottom")
    }

    @Test
    fun aTurnedTopHeldParallelToTheBottomIsFlatAgain() {
        val about = RotationAxis.Edge(EdgeReference(top, FaceReference("F1.side0")))
        val turned = block.adding("tilt", FaceRotation(top, about, "10 deg").alone()).first
        val held = turned.adding("level", FaceConstraintFeature(bottom, top, FaceConstraintKind.PARALLEL)).first
        val normal = plane(evaluate(held), "F1.top").frame.z
        assertEquals(1.0, abs(normal dot Vec3.Z), 1e-9, "level again: $normal")
    }

    @Test
    fun aLowerBlocksTopHeldCoincidentWithTheTallerOnesRisesToIt() {
        val low = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "8 mm", origin = listOf("60 mm", "0 mm", "0 mm"))
        val two = block.adding("post", low).first
        val held = two.adding("flush", FaceConstraintFeature(top, FaceReference("F2.top"), FaceConstraintKind.COINCIDENT)).first
        val evaluation = evaluate(held)
        assertEquals(20.0, plane(evaluation, "F2.top", "F2").frame.origin.z, 1e-9, "flush with the block's top")
        assertEquals(10.0 * 10.0 * 20.0, volume(evaluation, "F2"), 1e-6)
    }

    @Test
    fun aDistanceBetweenFacesThatAreNotParallelSaysWhy() {
        val evaluation = Evaluator().evaluate(
            block.adding("odd", FaceConstraintFeature(FaceReference("F1.side0"), top, FaceConstraintKind.DISTANCE, "5 mm")).first,
        )
        val failed = assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
        assertTrue("not parallel" in failed.problem.message, failed.problem.message)
        assertTrue(failed.problem.faces.isNotEmpty(), "where: the two faces")
    }

    @Test
    fun aConstraintIsSavedAndReadBackAsItWasWritten() {
        val part = block.adding("height", FaceConstraintFeature(bottom, top, FaceConstraintKind.DISTANCE, "thick")).first
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single()
        assertEquals(part.features.last().definition, read.features.last().definition)
    }

    @Test
    fun aDistanceHeldOnAMirrorImageOpensAsALinkWithNothingLaidOut() {
        val (image, bottomOf, topOf) = Triple(BodyId("F2"), FaceReference("F2.F1.bottom"), FaceReference("F2.F1.top"))
        val part = block.adding("image", MirrorFeature(FeatureId("F1"), body = BodyId("F1"))).first
            .adding("height", FaceConstraintFeature(bottomOf, topOf, FaceConstraintKind.DISTANCE, "35 mm", image)).first
        val evaluation = evaluate(part)
        assertEquals(40.0 * 30.0 * 35.0, volume(evaluation, "F2"), 1e-6, "the image's top held 35 from its bottom")
        val before = LaidOut.count
        val (upgraded, links) = Upgrades.linkingConstraints(part, evaluation, HELD_AS_ELEMENTS)
        assertEquals(before, LaidOut.count, "volumes laid out, upgrading")
        val move = assertIs<FaceMoveFeature>(upgraded.features.last().definition)
        assertEquals("15.0 mm", move.distance, "the top's extension by as far as the constraint moved it")
        val anchor = assertIs<Anchor.OnFace>(links.single().to)
        assertEquals("35 mm", links.single().offset)
        // The image's bottom is its source's, reflected: held at the same place of it as the source's own would be.
        val source = block.adding("height", FaceConstraintFeature(bottom, top, FaceConstraintKind.DISTANCE, "35 mm")).first
        val (_, sourceLinks) = Upgrades.linkingConstraints(source, evaluate(source), HELD_AS_ELEMENTS)
        val sourceAnchor = assertIs<Anchor.OnFace>(sourceLinks.single().to)
        assertTrue(
            anchor.at.zip(sourceAnchor.at).all { (a, b) ->
                abs(a - b) < 1e-9
            },
            "${anchor.at} on the image, ${sourceAnchor.at} on its source",
        )
        assertEquals(image, anchor.face.body, "held on the image's own bottom")
    }

    private companion object {
        // A format in which a face held at a distance from another was still an element of its own.
        const val HELD_AS_ELEMENTS = 123
    }
}
