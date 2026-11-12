package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Round faces held: on another's axis, touching a face, or at a radius or diameter, through every change before them. */
class RoundFaceConstraintTest {
    // A 60 x 40 x 10 plate, a hole of radius 5 through it at (20, 20) and another of radius 3 at (40, 25).
    private val plate = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "10 mm")).first
        .adding("hole", hole("5 mm", "20 mm", "20 mm")).first
        .adding("pin", hole("3 mm", "40 mm", "25 mm")).first

    private fun hole(radius: String, x: String, y: String) =
        ExtrudeFeature(ProfileDefinition.Circle(radius), "-20 mm", origin = listOf(x, y, "15 mm"), operation = Operation.Cut())

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun wall(feature: String): FaceReference = evaluate(plate).bodies.getValue(BodyId("F1")).faces
        .single { it.surface is Cylinder && it.name.value.startsWith("$feature.") }.name.value.let(::FaceReference)

    private fun cylinder(evaluation: Evaluation, wall: FaceReference) = evaluation.bodies.getValue(BodyId("F1")).faces
        .single { it.name.value == wall.value }.surface as Cylinder

    private fun volume(evaluation: Evaluation) = MassProperties.of(evaluation.bodies.getValue(BodyId("F1"))).volume

    @Test
    fun aHoleHeldConcentricWithAnotherMovesOntoItsAxis() {
        val (big, small) = wall("F2") to wall("F3")
        val evaluation = evaluate(plate.adding("on axis", FaceConstraintFeature(big, small, FaceConstraintKind.CONCENTRIC)).first)
        val axis = cylinder(evaluation, small).frame.origin
        assertEquals(20.0, axis.x, 1e-9)
        assertEquals(20.0, axis.y, 1e-9)
    }

    @Test
    fun aHoleHeldAtADiameterHoldsItThroughAChangedHole() {
        val held = plate.adding("size", FaceConstraintFeature(wall("F2"), wall("F2"), FaceConstraintKind.DIAMETER, "14 mm")).first
        assertEquals(7.0, cylinder(evaluate(held), wall("F2")).radius, 1e-9)
        val smaller = held.updating(FeatureId("F2")) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Circle("4 mm")))
        }
        val evaluation = evaluate(smaller)
        assertEquals(7.0, cylinder(evaluation, wall("F2")).radius, 1e-9, "made again, still 14 across")
        assertEquals(60.0 * 40.0 * 10.0 - PI * (49.0 + 9.0) * 10.0, volume(evaluation), 1e-6)
    }

    /** The plate with round posts beside it, each its own body: radius 5 at (80, 20), radius 3 at (100, 20). */
    private val posted = plate
        .adding("post", post("5 mm", "80 mm")).first
        .adding("peg", post("3 mm", "100 mm")).first

    private fun post(radius: String, x: String) =
        ExtrudeFeature(ProfileDefinition.Circle(radius), "10 mm", origin = listOf(x, "20 mm", "0 mm"), operation = Operation.NewBody)

    private fun roundOf(evaluation: Evaluation, body: String) =
        evaluation.bodies.getValue(BodyId(body)).faces.single { it.surface is Cylinder }

    /** The plate's end at x = 60. */
    private fun end(): FaceReference = evaluate(plate).bodies.getValue(BodyId("F1")).faces
        .single { it.surface is Plane && abs((it.surface as Plane).frame.origin.x - 60.0) < 1e-9 && it.bounds.min.x > 59.0 }
        .name.value.let(::FaceReference)

    @Test
    fun aPostHeldTangentToThePlatesEndComesToTouchIt() {
        val wall = FaceReference(roundOf(evaluate(posted), "F4").name.value)
        val evaluation = evaluate(posted.adding("touch", FaceConstraintFeature(end(), wall, FaceConstraintKind.TANGENT)).first)
        assertEquals(65.0, (roundOf(evaluation, "F4").surface as Cylinder).frame.origin.x, 1e-9, "its side on the plate's end")
    }

    @Test
    fun aPegHeldTangentToAPostComesToTouchItsSide() {
        val evaluated = evaluate(posted)
        val (post, peg) = FaceReference(roundOf(evaluated, "F4").name.value) to FaceReference(roundOf(evaluated, "F5").name.value)
        val evaluation = evaluate(posted.adding("touch", FaceConstraintFeature(post, peg, FaceConstraintKind.TANGENT)).first)
        assertEquals(88.0, (roundOf(evaluation, "F5").surface as Cylinder).frame.origin.x, 1e-9, "5 and 3 from the post's axis")
    }

    @Test
    fun thePlatesEndHeldTangentToAPostReachesIt() {
        val wall = FaceReference(roundOf(evaluate(posted), "F4").name.value)
        val evaluation = evaluate(posted.adding("reach", FaceConstraintFeature(wall, end(), FaceConstraintKind.TANGENT)).first)
        assertEquals(75.0 * 40.0 * 10.0 - PI * (25.0 + 9.0) * 10.0, volume(evaluation), 1e-6, "its end at x = 75")
    }

    @Test
    fun aRadiusOnAFlatFaceSaysWhy() {
        val top = FaceReference("F1.top")
        val evaluation = Evaluator().evaluate(plate.adding("odd", FaceConstraintFeature(top, top, FaceConstraintKind.RADIUS, "4 mm")).first)
        val failed = assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
        assertTrue("not round" in failed.problem.message, failed.problem.message)
    }
}
