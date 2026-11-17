package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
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
    fun aHoleHeldConcentricWithAWiderHoleItWouldLieInsideIsRefused() {
        // Report 385: the narrow hole on the wide one's axis would hang wholly inside it.
        val (big, small) = wall("F2") to wall("F3")
        val evaluation = Evaluator().evaluate(
            plate.adding("on axis", FaceConstraintFeature(big, small, FaceConstraintKind.CONCENTRIC)).first,
        )
        val failed = assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
        assertTrue("wholly inside" in failed.problem.message, failed.problem.message)
        assertEquals(40.0, cylinder(evaluation, small).frame.origin.x, 1e-9, "left where it was")
    }

    @Test
    fun aHoleHeldConcentricWithAShallowWiderOneRunsOnBelowIt() {
        // A counterbore: the wide hole 4 deep from the top, the narrow one through, so it runs on below it. No stretching
        // of the faces carries the narrow wall's loop onto the wide hole's floor: the hole is bored again there.
        val bored = Part()
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "10 mm")).first
            .adding(
                "bore",
                ExtrudeFeature(
                    ProfileDefinition.Circle("5 mm"),
                    "-4 mm",
                    origin = listOf("20 mm", "20 mm", "10 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
            .adding("pin", hole("3 mm", "40 mm", "25 mm")).first
        val walls = Evaluator().evaluate(bored).bodies.getValue(BodyId("F1")).faces.filter { it.surface is Cylinder }
        val (big, small) = listOf("F2.", "F3.").map { prefix ->
            FaceReference(walls.single { it.name.value.startsWith(prefix) }.name.value)
        }
        val evaluation = Evaluator().evaluate(
            bored.adding("on axis", FaceConstraintFeature(big, small, FaceConstraintKind.CONCENTRIC)).first,
        )
        assertIs<FeatureOutcome.Done>(evaluation.outcomes.values.last())
        assertEquals(20.0, cylinder(evaluation, small).frame.origin.x, 1e-9, "on the wide hole's axis")
        assertEquals(60.0 * 40.0 * 10.0 - PI * (25.0 * 4.0 + 9.0 * 6.0), volume(evaluation), 1e-6, "the narrow hole below the wide one")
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

    /** A fillet is a round face too: held at a radius it is the fillet of that radius, through a change of the one before it. */
    @Test
    fun aFilletHeldAtARadiusIsTheFilletOfThatRadius() {
        fun rounded(radius: String) = plate.adding(
            "round",
            BlendFeature(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))), radius),
        ).first
        val was = evaluate(rounded("3 mm")).bodies.getValue(BodyId("F1"))
        val fillet = FaceReference(Rounds.of(was).single().face.value)
        val held = rounded("3 mm").adding("size", FaceConstraintFeature(fillet, fillet, FaceConstraintKind.RADIUS, "1.5 mm")).first
        assertEquals(volume(evaluate(rounded("1.5 mm"))), volume(evaluate(held)), 1e-9, "as rounded at 1.5")
        val wider = held.updating(FeatureId("F4")) { it.copy(definition = (it.definition as BlendFeature).copy(size = "2 mm")) }
        assertEquals(volume(evaluate(rounded("1.5 mm"))), volume(evaluate(wider)), 1e-9, "made again, still 1.5")
    }

    @Test
    fun aRadiusOnAFlatFaceSaysWhy() {
        val top = FaceReference("F1.top")
        val evaluation = Evaluator().evaluate(plate.adding("odd", FaceConstraintFeature(top, top, FaceConstraintKind.RADIUS, "4 mm")).first)
        val failed = assertIs<FeatureOutcome.Failed>(evaluation.outcomes.values.last())
        assertTrue("not round" in failed.problem.message, failed.problem.message)
    }
}
