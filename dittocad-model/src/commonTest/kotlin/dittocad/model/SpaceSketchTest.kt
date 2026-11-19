package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.ModelPlace
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SpaceConstraint
import dittocad.model.document.SweepFeature
import dittocad.model.document.UsedEdge
import dittocad.model.document.addingSpaceLine
import dittocad.model.document.addingSpacePoint
import dittocad.model.document.spaceConstrained
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.faces
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Sketches drawn in space, held to the faces and axes of the model, solved as the model is made and kept in its file. */
class SpaceSketchTest {
    private val block = FeatureId("F1")
    private val top = ModelPlace.Face(FaceLink(BodyId(block.value), "${block.value}.top"))

    /** A block 10 mm tall, and a sketch in space: a post from a point on its top straight up Z, 15 mm long. */
    private fun post(length: String? = "15 mm"): Part {
        val withBlock = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm")).first
        val (one, foot) = SketchDefinition().addingSpacePoint(3.0, 2.0, 8.0)
        val (two, head) = one.addingSpacePoint(3.5, 2.5, 20.0)
        val (drawn, line) = two.addingSpaceLine(foot, head)
        var sketch = drawn.spaceConstrained(SpaceConstraint.On(foot, top))
            .spaceConstrained(SpaceConstraint.Along(line, ModelPlace.OfAxis(Axis.Z)))
        if (length != null) sketch = sketch.spaceConstrained(SpaceConstraint.Length(line, length))
        return withBlock.adding("post", SketchFeature(sketch)).first
    }

    @Test
    fun aPostStandsOnTheTopFaceUpZ() {
        val evaluation = Evaluator().evaluate(post())
        assertEquals(emptyList(), evaluation.problems)
        val solved = evaluation.spaceSketches.values.single()
        assertTrue(solved.problems.isEmpty(), "${solved.problems}")
        val (foot, head) = solved.points.values.toList()
        assertTrue(abs(foot.z - 10.0) < 1e-6, "on the top: $foot")
        assertTrue(abs(head.z - 25.0) < 1e-6 && abs(head.x - foot.x) < 1e-6 && abs(head.y - foot.y) < 1e-6, "15 up: $head")
        assertEquals(2, solved.freedom, "the foot slides about the top, the post with it")
    }

    @Test
    fun withoutItsLengthThePostCanAlsoGrow() {
        assertEquals(3, Evaluator().evaluate(post(length = null)).spaceSketches.values.single().freedom)
    }

    @Test
    fun aFaceNoLongerThereIsSaidAndTheRestStillSolves() {
        val part = post()
        val gone = part.copy(features = part.features.filterNot { it.id == block })
        val solved = Evaluator().evaluate(gone).spaceSketches.values.single()
        assertEquals(1, solved.problems.size, "${solved.problems}")
        assertEquals("constraint #1 of the sketch in space holds to a face of F1 that is not there now", solved.problems.single().message)
    }

    @Test
    fun aTopASlotCutInTwoStillHoldsThePostAsItLiesOnOnePlane() {
        // A slot through the block across its middle, clear of the post's foot: the top is now two faces of one plane.
        val part = post()
        val slot = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "30 mm"),
            "10 mm",
            origin = listOf("8 mm", "-10 mm", "0 mm"),
            operation = Operation.Cut(),
        )
        val evaluation = Evaluator().evaluate(part.adding("slot", slot).first)
        assertEquals(2, top.link.faces(evaluation.bodies).size, "the top cut in two")
        val solved = evaluation.spaceSketches.values.single()
        assertTrue(solved.problems.isEmpty(), "${solved.problems}")
        val (foot, _) = solved.points.values.toList()
        assertTrue(abs(foot.z - 10.0) < 1e-6, "on the top: $foot")
    }

    @Test
    fun eachConstraintThatCannotBeSetUpSaysItsOwnReason() {
        val part = post(length = "width + 1")
        val solved = Evaluator().evaluate(part).spaceSketches.values.single()
        assertEquals(1, solved.problems.size, "${solved.problems}")
        val message = solved.problems.single().message
        assertTrue(message.startsWith("constraint #3 of the sketch in space: length 'width + 1'"), message)
        assertTrue("not there now" !in message, "a size that does not evaluate is not a face gone: $message")
    }

    @Test
    fun aPointHeldOnARoundEdgeLiesOnItsCircle() {
        // A rod 10 mm round and 10 mm tall: a point drawn off its top rim is held on the rim, in its plane and round its axis.
        val rod = Part().adding("rod", ExtrudeFeature(ProfileDefinition.Circle("10 mm"), "10 mm")).first
        val rim = UsedEdge(BodyId(block.value), EdgeReference(FaceReference("${block.value}.side0"), FaceReference("${block.value}.top")))
        val (drawn, point) = SketchDefinition().addingSpacePoint(7.0, 1.0, 9.0)
        val part = rod.adding("held", SketchFeature(drawn.spaceConstrained(SpaceConstraint.On(point, ModelPlace.Edge(rim))))).first
        val solved = Evaluator().evaluate(part).spaceSketches.values.single()
        assertEquals(emptyList(), solved.problems)
        val at = solved.points.values.single()
        assertTrue(abs(at.z - 10.0) < 1e-6 && abs(hypot(at.x, at.y) - 10.0) < 1e-6, "on the rim: $at")
        assertEquals(1, solved.freedom, "it slides round the rim")
    }

    @Test
    fun aSketchInSpaceIsKeptInTheFile() {
        val part = post()
        assertEquals(Document.of(part).parts, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts)
    }

    @Test
    fun aDiscSweptAlongAPathThatTurnsOutOfAnyPlane() {
        // Up Z 20, along X 15, then along Y 10: three lines meeting end to end, in no one plane.
        var path = SketchDefinition()
        val corners = listOf(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 0.0, 20.0), Vec3(15.0, 0.0, 20.0), Vec3(15.0, 10.0, 20.0)).map { at ->
            path.addingSpacePoint(at.x, at.y, at.z).also { path = it.first }.second
        }
        val lines = corners.zipWithNext().map { (a, b) -> path.addingSpaceLine(a, b).also { path = it.first }.second }
        val (withDisc, centre) = SketchDefinition().addingPoint(0.0, 0.0)
        val disc = withDisc.addingCurve { SketchCurve.Circle(it, centre, 2.0) }.first
        val (first, profile) = Part().adding("profile", SketchFeature(disc))
        val (second, along) = first.adding("path", SketchFeature(path))
        val part = second.adding("swept", SweepFeature(ProfileDefinition.Sketched(profile), PathReference.Curves(along, lines))).first
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        val body = evaluation.bodies.values.single()
        assertEquals(emptyList(), BodyCheck.findings(body))
        val volume = MassProperties.of(body).volume
        val expected = PI * 4.0 * 45.0
        assertTrue(abs(volume - expected) < expected * 0.01, "a tube 45 long: $volume against $expected")
        assertTrue(
            abs(body.bounds.max.y - 10.0) < 0.1 && abs(body.bounds.max.x - 17.0) < 0.1 && abs(body.bounds.max.z - 22.0) < 0.1,
            "out to the path's end: ${body.bounds}",
        )
    }
}
