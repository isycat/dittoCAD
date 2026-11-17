package dittocad.model

import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.ModelPlace
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SpaceConstraint
import dittocad.model.document.addingSpaceLine
import dittocad.model.document.addingSpacePoint
import dittocad.model.document.spaceConstrained
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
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
        assertTrue(solved.problems.single().message.contains("#1"))
    }

    @Test
    fun aSketchInSpaceIsKeptInTheFile() {
        val part = post()
        assertEquals(Document.of(part).parts, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts)
    }
}
