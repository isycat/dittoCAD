package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Cutting
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Side
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.pieceId
import dittocad.model.evaluation.relinking
import dittocad.model.evaluation.unlinking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Report 27: a construction plane on a face, linked to it and moved off it, that follows the face and what reads it. */
class FacePlaneTest {
    private val plate = FeatureId("F1")

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    /** A 40 × 30 × [height] plate, and a plane on its top moved 5 out from it. */
    private fun planed(height: String = "10 mm"): Pair<Part, FeatureId> = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), height)).first
        .adding(
            "plane",
            ConstructionFeature(
                Datum.OnFace(FaceLink(BodyId(plate.value), "${plate.value}.top"), listOf("0 mm", "0 mm", "5 mm")),
            ),
        )

    private fun planeAt(evaluation: Evaluation, plane: FeatureId) = assertIs<DatumGeometry.Plane>(evaluation.datums[plane]).frame

    @Test
    fun aPlaneOnAFaceLiesOffItAndFollowsItAsItMoves() {
        val (part, plane) = planed()
        val frame = planeAt(evaluate(part), plane)
        assertNear(15.0, frame.origin.z, "5 above the plate's top")
        assertTrue(frame.z.distanceTo(Vec3.Z) <= 1e-12, "its normal out of the plate")
        val (thicker, _) = planed("12 mm")
        assertNear(17.0, planeAt(evaluate(thicker), plane).origin.z, "the plate thicker, the plane rose with its top")
    }

    @Test
    fun aPlaneOnAFaceThatCutsSplitsWhereTheFaceLeavesIt() {
        // The plane 4 into the plate from its top, its normal out of the plate: in front of it lies the plate's top 4.
        fun cut(height: String): Evaluation = evaluate(
            Part()
                .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), height)).first
                .adding(
                    "plane",
                    ConstructionFeature(
                        Datum.OnFace(FaceLink(BodyId(plate.value), "${plate.value}.top"), listOf("0 mm", "0 mm", "-4 mm")),
                        Cutting(),
                    ),
                ).first,
        )
        val plane = FeatureId("F2")
        val (behind, inFront) = listOf(Side.BEHIND, Side.IN_FRONT).map { pieceId(plane, BodyId(plate.value), it, 1) }
        listOf("10 mm" to 6.0, "12 mm" to 8.0).forEach { (height, level) ->
            val evaluation = cut(height)
            assertNear(level, planeAt(evaluation, plane).origin.z, "the plane 4 under a top at $height")
            assertEquals(setOf(behind, inFront), evaluation.bodies.keys, "the plate gives way to its two pieces")
            assertNear(1200.0 * level, MassProperties.of(evaluation.bodies.getValue(behind)).volume, "under the plane")
            assertNear(1200.0 * 4.0, MassProperties.of(evaluation.bodies.getValue(inFront)).volume, "over the plane")
        }
    }

    @Test
    fun whatRunsUpToItIsDrawnOnItOrIsReflectedInItFollowsItToo() {
        val (part, plane) = planed()
        val (upTo, post) = part.adding(
            "post",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("4 mm", "4 mm"),
                "1 mm",
                origin = listOf("50 mm", "0 mm", "0 mm"),
                extent = Extent.UpTo(plane),
            ),
        )
        val (withSketch, sketch) = upTo.adding("on it", SketchFeature(square(SketchDefinition(on = plane))))
        val (raised, boss) = withSketch.adding("boss", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "2 mm"))
        val (mirrored, image) = raised.adding("image", MirrorFeature(plate, PlaneReference.Construction(plane)))
        val evaluation = evaluate(mirrored)
        val body = { feature: FeatureId -> evaluation.bodies.getValue(BodyId.of(feature)) }
        assertNear(15.0, body(post).bounds.max.z, "the post runs up to the plane")
        assertNear(15.0, body(boss).bounds.min.z, "the boss stands on the plane")
        assertNear(20.0, body(image).bounds.min.z, "the plate reflected in the plane lies 5 above it")
        assertNear(40.0 * 30.0 * 10.0, MassProperties.of(body(image)).volume, "the plate's image")
        val thicker = mirrored.updating(plate) { feature ->
            feature.copy(definition = (feature.definition as ExtrudeFeature).copy(distance = "12 mm"))
        }
        val moved = evaluate(thicker)
        assertNear(17.0, moved.bodies.getValue(BodyId.of(post)).bounds.max.z, "the post follows the plane")
        assertNear(17.0, moved.bodies.getValue(BodyId.of(boss)).bounds.min.z, "the boss too")
    }

    /** [sketch] with a 5 mm square at its origin. */
    private fun square(sketch: SketchDefinition): SketchDefinition {
        var drawn = sketch
        val corners = listOf(0.0 to 0.0, 5.0 to 0.0, 5.0 to 5.0, 0.0 to 5.0).map { (x, y) ->
            drawn.addingPoint(x, y).also { drawn = it.first }.second
        }
        corners.indices.forEach { i -> drawn = drawn.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.first }
        return drawn
    }

    @Test
    fun aPlaneWhoseFaceIsGoneWaitsAndOneUnlinkedStaysWhereItLay() {
        val (part, plane) = planed()
        val gone = part.updating(plane) {
            it.copy(definition = ConstructionFeature(Datum.OnFace(FaceLink(BodyId(plate.value), "${plate.value}.nowhere"))))
        }
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(gone).outcomes[plane]).problem
        assertTrue("not there now" in problem.message, problem.message)
        val link = Link.Face(FaceLink(BodyId(plate.value), "${plate.value}.top"))
        assertEquals(listOf(link), part.linksOf(plane))
        val unlinked = assertNotNull(part.unlinking(plane, link, evaluate(part)))
        assertEquals(listOf(link), unlinked.frozenOf(plane))
        val thicker = unlinked.updating(plate) { feature ->
            feature.copy(definition = (feature.definition as ExtrudeFeature).copy(distance = "12 mm"))
        }
        assertNear(15.0, planeAt(evaluate(thicker), plane).origin.z, "fixed where it lay, the plate's top now above it")
        assertEquals(part, unlinked.relinking(plane, link), "linked again as it was")
        assertEquals(unlinked, DocumentFormat.decode(DocumentFormat.encode(Document.of(unlinked))).parts.single(), "reads back as written")
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single(), "linked, too")
    }
}
