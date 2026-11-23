package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facePointAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A link made by snapping is solved by the evaluation as it reaches the feature it holds: one evaluation after what the
 * link reaches changes leaves what it holds on it, with no second evaluation and no window.
 */
class LinkSolvingTest {
    private val plate = FeatureId("F1")
    private val post = FeatureId("F2")
    private val second = FeatureId("F3")

    /** A plate [thickness] thick, a post beside it and a second post beside that, each 10 mm tall, [height] the post's. */
    private fun part(height: String = "10 mm"): Part = Part().withParameter("thickness", "20 mm").withParameter("height", "10 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
        .adding(
            "post",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), height, origin = listOf("-30 mm", "0 mm", "0 mm")),
        ).first
        .adding("second", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "10 mm", origin = listOf("-50 mm", "5 mm", "0 mm"))).first

    /** The place on the top of [maker]'s volume, among [evaluation]'s bodies, at its middle. */
    private fun topOf(part: Part, evaluation: Evaluation, maker: FeatureId): Anchor.OnFace {
        val body = BodyId(maker.value)
        val solid = evaluation.bodies.getValue(body)
        val top = solid.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.99 }
        val middle = (solid.bounds.min + solid.bounds.max) * 0.5
        return assertIs(facePointAt(part.id, body, top, middle.copy(z = solid.bounds.max.z), evaluation.bodies))
    }

    private fun heightOf(evaluation: Evaluation, maker: FeatureId) = evaluation.bodies.getValue(BodyId(maker.value)).bounds.max.z

    /** [document] with [held]'s height linked to the top of [to], standing [offset] off it. */
    private fun linking(document: Document, held: FeatureId, to: FeatureId, offset: String = ""): Document {
        val part = document.parts.single()
        val anchor = topOf(part, Evaluator().evaluate(part), to)
        return document.linkingSnap(
            SnapLink(SnappedHandle(part.id, HandleOwner.Feature(held), listOf(HandleNames.DISTANCE)), anchor, offset),
        )
    }

    private fun thick(document: Document, thickness: String): Document =
        document.updatingPart(document.parts.single().id) { it.withParameter("thickness", thickness) }

    @Test
    fun aPostLinkedToThePlatesTopIsOnItAfterOneEvaluation() {
        val evaluator = Evaluator()
        val document = thick(linking(Document.of(part()), post, plate), "26 mm")
        val evaluation = evaluator.evaluate(document, document.parts.single().id)
        assertEquals(26.0, heightOf(evaluation, plate), 1e-9)
        assertEquals(26.0, heightOf(evaluation, post), 1e-9, "the post's top on the plate's")
        assertEquals("26 mm", (evaluation.solved.getValue(post).definition as ExtrudeFeature).distance, "written as a drag writes it")
    }

    @Test
    fun aChainOfLinksIsSolvedInOneEvaluation() {
        val linked = linking(linking(Document.of(part()), post, plate), second, post)
        val document = thick(linked, "23.5 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(23.5, heightOf(evaluation, post), 1e-9)
        assertEquals(23.5, heightOf(evaluation, second), 1e-9, "the second post on the first's top")
        assertEquals(setOf(post, second), evaluation.solved.keys)
    }

    @Test
    fun aLinkAtADistanceStandsOffItsPlace() {
        val document = thick(linking(Document.of(part()), post, plate, offset = "2 mm"), "25 mm")
        assertEquals(27.0, heightOf(Evaluator().evaluate(document, document.parts.single().id), post), 1e-9)
    }

    @Test
    fun aLinkAlreadyHeldSolvesNothing() {
        val document = linking(Document.of(part()), post, plate)
        val evaluator = Evaluator()
        val first = evaluator.evaluate(document, document.parts.single().id)
        val held = document.updatingPart(document.parts.single().id) { part ->
            part.updating(post) { first.solved.getValue(it.id) }
        }
        assertTrue(evaluator.evaluate(held, held.parts.single().id).solved.isEmpty(), "nothing to solve once written")
    }

    @Test
    fun aHeightAParameterSetsIsLeftToTheWindow() {
        val document = thick(linking(Document.of(part(height = "height")), post, plate), "26 mm")
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertTrue(evaluation.solved.isEmpty(), "a drag sets the parameter, which the model does not solve yet")
        assertEquals(10.0, heightOf(evaluation, post), 1e-9)
    }
}
