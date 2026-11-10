package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A feature's volume reflected in a plane, made as a body or acting as the feature's own did. */
class MirrorTest {
    private fun evaluate(part: Part, evaluator: Evaluator = Evaluator()): Evaluation = evaluator.evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun massOf(evaluation: Evaluation, id: BodyId) = MassProperties.of(evaluation.bodies.getValue(id))

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) <= 1e-6, "$what: expected $expected, got $actual")

    /** A 100 × 20 × 10 mm plate, and a 3 mm hole through its plane at [x], halfway across. */
    private fun plateWithHole(x: String = "10 mm", radius: String = "3 mm"): Triple<Part, FeatureId, FeatureId> {
        val (plate, block) = Part().adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("100 mm", "20 mm"), "10 mm"))
        val hole = FeatureDefinition.Extrude(
            ProfileDefinition.Circle(radius),
            "10 mm",
            origin = listOf(x, "10 mm", "0 mm"),
            operation = Operation.Cut(),
        )
        val (holed, cut) = plate.adding("hole", hole)
        return Triple(holed, block, cut)
    }

    /** A 10 × 20 × 30 mm block with its corner at (5, 0, 0). */
    private fun block(): Pair<Part, FeatureId> = Part().adding(
        "block",
        FeatureDefinition.Extrude(ProfileDefinition.Rectangle("10 mm", "20 mm"), "30 mm", origin = listOf("5 mm", "0 mm", "0 mm")),
    )

    @Test
    fun aBlockReflectedInAPlaneOrAConstructionPlaneIsANewBodyOnItsOtherSide() {
        val (part, source) = block()
        val (mirrored, mirror) = part.adding("image", FeatureDefinition.Mirror(source))
        val evaluation = evaluate(mirrored)
        val image = massOf(evaluation, BodyId.of(mirror))
        assertNear(6000.0, image.volume, "the image's volume")
        assertNear(Vec3(-10.0, 10.0, 15.0), image.centroid, "in the YZ plane, x turned round")
        val names = evaluation.bodies.getValue(BodyId.of(mirror)).faces.map { it.name.value }
        assertTrue(names.all { it.startsWith("${mirror.value}.${source.value}.") }, "named for the mirror, then the source: $names")
        val (planed, plane) = part.adding(
            "plane",
            FeatureDefinition.Construction(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "40 mm"))),
        )
        val (above, over) = planed.adding("image", FeatureDefinition.Mirror(source, PlaneReference.Construction(plane)))
        assertNear(Vec3(10.0, 10.0, 65.0), massOf(evaluate(above), BodyId.of(over)).centroid, "reflected in z = 40")
    }

    @Test
    fun aBlockReflectedInItsOwnSideAndJoinedIsTwiceAsLong() {
        val (part, source) = block()
        val side = FaceLink(BodyId(source.value), "${source.value}.side1")
        val (joined, _) = part.adding("image", FeatureDefinition.Mirror(source, PlaneReference.Face(side), Operation.Add()))
        val mass = massOf(evaluate(joined), BodyId(source.value))
        assertNear(12000.0, mass.volume, "the block and its image")
        assertNear(Vec3(15.0, 10.0, 15.0), mass.centroid, "about the side at x = 15")
    }

    @Test
    fun aHoleReflectedAcrossThePlatesMiddleCutsAgainAndFollowsTheHolesEdits() {
        val (part, plate, hole) = plateWithHole()
        val middle = PlaneReference.Principal(SketchPlane.YZ, listOf("50 mm", "0 mm", "0 mm"))
        val (mirrored, _) = part.adding("other", FeatureDefinition.Mirror(hole, middle, Operation.Cut()))
        val evaluator = Evaluator()
        val mass = massOf(evaluate(mirrored, evaluator), BodyId(plate.value))
        assertNear(20000.0 - 2 * PI * 9.0 * 10.0, mass.volume, "two holes")
        assertNear(Vec3(50.0, 10.0, 5.0), mass.centroid, "symmetric about the middle")
        // A hole beside the plate cuts nothing, so widening it changes no body; its image in the plate still follows it.
        val (beside, besidePlate, outside) = plateWithHole(x = "110 mm")
        val sixty = PlaneReference.Principal(SketchPlane.YZ, listOf("60 mm", "0 mm", "0 mm"))
        val (reflected, _) = beside.adding("other", FeatureDefinition.Mirror(outside, sixty, Operation.Cut()))
        assertNear(
            20000.0 - PI * 9.0 * 10.0,
            massOf(evaluate(reflected, evaluator), BodyId(besidePlate.value)).volume,
            "its image at x = 10",
        )
        val wider = reflected.updating(outside) { feature ->
            feature.copy(definition = (feature.definition as FeatureDefinition.Extrude).copy(profile = ProfileDefinition.Circle("4 mm")))
        }
        assertNear(20000.0 - PI * 16.0 * 10.0, massOf(evaluate(wider, evaluator), BodyId(besidePlate.value)).volume, "widened")
    }

    @Test
    fun aSourceThatMadeNothingAPlaneNotThereOrAFaceNotFlatAreProblemsAndAMirrorReadsBackAsWritten() {
        val (part, source) = block()
        val (sketched, sketch) = part.adding("sketch", FeatureDefinition.Sketch(SketchDefinition()))
        val cases = listOf(
            FeatureDefinition.Mirror(sketch) to "made nothing to repeat",
            FeatureDefinition.Mirror(source, PlaneReference.Construction(FeatureId("F99"))) to "is not there",
            FeatureDefinition.Mirror(source, PlaneReference.Face(FaceLink(BodyId(source.value), "${source.value}.nowhere"))) to
                "is not there now",
        )
        cases.forEach { (definition, said) ->
            val (failing, mirror) = sketched.adding("image", definition)
            val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(failing).outcomes[mirror]).problem
            assertTrue(said in problem.message, problem.message)
        }
        val (round, post) = Part().adding("post", FeatureDefinition.Extrude(ProfileDefinition.Circle("5 mm"), "10 mm"))
        val curved = FeatureDefinition.Mirror(post, PlaneReference.Face(FaceLink(BodyId(post.value), "${post.value}.side0")))
        val (bent, mirror) = round.adding("image", curved)
        val problem = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(bent).outcomes[mirror]).problem
        assertTrue("is not flat" in problem.message, problem.message)
        val (written, _) = part.adding(
            "image",
            FeatureDefinition.Mirror(source, PlaneReference.Principal(SketchPlane.XZ, listOf("1 mm", "2 mm", "3 mm"))),
        )
        assertEquals(written, DocumentFormat.decode(DocumentFormat.encode(Document.of(written))).parts.single(), "reads back as written")
    }
}
