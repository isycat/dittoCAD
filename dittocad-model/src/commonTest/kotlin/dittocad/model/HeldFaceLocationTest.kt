package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RotationAxis
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.middleOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * A face whose holder locates it and also turns it about a line that stays where it is, or grows it, linked by its place:
 * the run brings its middle to the link's place in one evaluation. Turned, its location moves it along where it faced
 * before its turn, as far as its turned face slides along the edges round it to get there; grown, as far as it is made.
 */
class HeldFaceLocationTest {
    private val plate = FeatureId("F1")
    private val post = FeatureId("F2")
    private val top = FaceReference("${post.value}.top")

    // Turned 10 degrees about a line along Y through the middle of the post's foot.
    private val turn = FaceRotation(top, RotationAxis.Fixed(listOf(-25.0, 5.0, 0.0), listOf(0.0, 1.0, 0.0)), "10 deg")

    /** A plate [thickness] thick and a 10 mm post beside it, 10 mm tall. */
    private fun part(): Part = Part().withParameter("thickness", "20 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
        .adding("post", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")))
        .first

    /** [part] with the post's top linked by its own place along Z to the plate's top, then the plate made 26 mm thick. */
    private fun linked(part: Part): Document {
        val evaluation = Evaluator().evaluate(part)
        val solid = evaluation.bodies.getValue(BodyId(plate.value))
        val face = solid.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.99 }
        val middle = (solid.bounds.min + solid.bounds.max) * 0.5
        val anchor =
            assertIs<Anchor.OnFace>(facePointAt(part.id, BodyId(plate.value), face, middle.copy(z = solid.bounds.max.z), evaluation.bodies))
        val handle = SnappedHandle(part.id, HandleOwner.Face(top), listOf(HandleNames.LOCATION[2]))
        return Document.of(part).linkingSnap(SnapLink(handle, anchor)).let { document ->
            document.updatingPart(part.id) { it.withParameter("thickness", "26 mm") }
        }
    }

    private fun middleOfTop(evaluation: Evaluation): Vec3 =
        middleOf(evaluation.bodies.getValue(BodyId(post.value)).faces.single { it.name.value == top.value })

    @Test
    fun aFaceLocatedAndTurnedByWhatMadeItIsBroughtToItsPlaceInOneEvaluation() {
        val document = linked(part().updating(post) { it.copy(faceRotations = listOf(turn)) })
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, middleOfTop(evaluation).z, 1e-3, "the turned top's middle on the plate's top")
        val located = evaluation.solved.getValue(post).faceLocations.single()
        assertEquals(listOf("0 mm", "0 mm"), located.location.take(2), "moved only the way it faced before its turn")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aFaceLocatedAndTurnedByItsExtensionIsBroughtToItsPlaceInOneEvaluation() {
        val (part, extension) = part().adding("extension", FaceMoveFeature(top, "0 mm", rotations = listOf(turn)))
        val document = linked(part)
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, middleOfTop(evaluation).z, 1e-3, "the turned top's middle on the plate's top")
        val moved = evaluation.solved.getValue(extension).definition as FaceMoveFeature
        assertEquals(listOf("0 mm", "0 mm"), moved.locations.single().location.take(2))
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aFaceLocatedByWhatMadeItGrownIsBroughtToItsPlaceInOneEvaluation() {
        // Grown twice about its foot: its top stands 20 mm up, and each millimetre it is moved as made moves it two.
        val grown = part().updating(post) {
            it.copy(location = listOf("-30 mm", "0 mm", "0 mm"), origin = listOf("-30 mm", "0 mm", "0 mm"), scale = "2")
        }
        val document = linked(grown)
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)

        assertEquals(26.0, middleOfTop(evaluation).z, 1e-9, "the grown top on the plate's top")
        assertEquals(listOf("0 mm", "0 mm", "3 mm"), evaluation.solved.getValue(post).faceLocations.single().location)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aFaceOfAGrownVolumeLinkedParallelTurnsInOneEvaluation() {
        val tilt =
            FaceRotation(FaceReference("${plate.value}.top"), RotationAxis.Fixed(listOf(35.0, 0.0, 20.0), listOf(0.0, 1.0, 0.0)), "tilt")
        val grown = part().withParameter("tilt", "0 deg").updating(plate) { it.copy(faceRotations = listOf(tilt)) }.updating(post) {
            it.copy(location = listOf("-30 mm", "0 mm", "0 mm"), origin = listOf("-30 mm", "0 mm", "0 mm"), scale = "2")
        }
        val anchor = linked(grown).snapLinks.single().to
        val handle = SnappedHandle(grown.id, HandleOwner.Face(top), listOf(HandleNames.FACING))
        val document = Document.of(grown).linkingSnap(SnapLink(handle, anchor)).updatingPart(grown.id) { it.withParameter("tilt", "6 deg") }
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        val normal = { maker: FeatureId, face: String ->
            evaluation.bodies.getValue(BodyId(maker.value)).faces.single { it.name.value == "${maker.value}.$face" }
                .let { it.normalAt(middleOf(it)).normalized() }
        }
        assertEquals(0.0, (normal(post, "top") cross normal(plate, "top")).length, 1e-9, "the grown top parallel to the plate's")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aFaceLocatedAndTurnedAboutItsOwnEdgeIsBroughtToItsPlaceInOneEvaluation() {
        // Turned 10 degrees about the edge it meets its first side at, a line that moves with it as it is located.
        val own = FaceRotation(top, RotationAxis.Edge(EdgeReference(top, FaceReference("${post.value}.side0"))), "10 deg")
        val document = linked(part().updating(post) { it.copy(faceRotations = listOf(own)) })
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, middleOfTop(evaluation).z, 1e-3, "the turned top's middle on the plate's top")
        val located = evaluation.solved.getValue(post).faceLocations.single()
        assertEquals(listOf("0 mm", "0 mm"), located.location.take(2), "moved only the way it faced before its turn")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun aFaceLocatedAndTurnedAboutItsOwnAxisIsBroughtToItsPlaceInOneEvaluation() {
        // Turned 10 degrees about its own first axis, through the middle of its corners, which moves with it.
        val own = FaceRotation(top, RotationAxis.OwnAxis(top, 0), "10 deg")
        val document = linked(part().updating(post) { it.copy(faceRotations = listOf(own)) })
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, middleOfTop(evaluation).z, 1e-3, "the turned top's middle on the plate's top")
        val located = evaluation.solved.getValue(post).faceLocations.single()
        assertEquals(listOf("0 mm", "0 mm"), located.location.take(2), "moved only the way it faced before its turn")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }
}
