package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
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

/**
 * However many elements the links made by snapping place anew, the part runs once to find them and once more with every
 * one of them placed: the work grows with their count, not its square.
 */
class LinkedRunsTest {
    private val plate = FeatureId("F1")

    /**
     * The plate and [count] elements side by side, each holding a post 10 mm square, standing 5 mm up from where it was
     * made where [placed], else as it was made: the part and the elements.
     */
    private fun row(count: Int, placed: Boolean): Pair<Part, List<ElementId>> {
        var part = Part().withParameter("thickness", "20 mm")
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("1000 mm", "40 mm"), "thickness")).first
        val elements = (0 until count).map { index ->
            val (with, element) = part.addingElement("holder $index")
            part = with.copy(
                elements = with.elements.map { if (it.id == element && placed) it.copy(location = listOf("0 mm", "0 mm", "5 mm")) else it },
            )
            val post =
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("${index * 20} mm", "0 mm", "0 mm"))
            part = part.adding("post $index", post, element = element).first
            element
        }
        return part to elements
    }

    /** A place on the plate's top, among [part]'s bodies. */
    private fun plateTop(part: Part): Anchor.OnFace {
        val evaluation = Evaluator().evaluate(part)
        val solid = evaluation.bodies.getValue(BodyId(plate.value))
        val top = solid.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.99 }
        val point = solid.bounds.max.copy(x = 500.0, y = 20.0)
        return assertIs(facePointAt(part.id, BodyId(plate.value), top, point, evaluation.bodies))
    }

    /** [part] with each of [elements]' location along Z linked to the plate's top, then the plate made 26 mm thick. */
    private fun linked(part: Part, elements: List<ElementId>): Document {
        val anchor = plateTop(part)
        val document = elements.fold(Document.of(part)) { linking, element ->
            linking.linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Element(element), listOf(HandleNames.LOCATION[2])), anchor))
        }
        return document.updatingPart(part.id) { it.withParameter("thickness", "26 mm") }
    }

    /** The runs evaluating [document] once more takes, after it is evaluated as [part] stood, and what it evaluates to. */
    private fun runsOf(part: Part, document: Document): Pair<Int, Evaluation> {
        val evaluator = Evaluator()
        evaluator.evaluate(document.updatingPart(part.id) { part }, part.id)
        val before = evaluator.partRuns
        val evaluation = checkNotNull(evaluator.evaluate(document, part.id))
        return evaluator.partRuns - before to evaluation
    }

    @Test
    fun everyElementItsLinksPlaceAnewIsPlacedInOneMoreRun() {
        val (part, elements) = row(8, placed = true)
        val (runs, evaluation) = runsOf(part, linked(part, elements))
        assertEquals(2, runs, "one run finding them all, one with them placed")
        assertEquals(8, evaluation.links.held.size, "the window has no link left to follow")
        elements.forEach { assertEquals(listOf("0 mm", "0 mm", "26 mm"), evaluation.links.elements.getValue(it).location) }
    }

    @Test
    fun everyElementStandingAsMadeItsLinksPlaceIsPlacedInOneMoreRun() {
        val (part, elements) = row(8, placed = false)
        val (runs, evaluation) = runsOf(part, linked(part, elements))
        assertEquals(2, runs, "one run finding them all, one with them placed")
        assertEquals(8, evaluation.links.held.size, "the window has no link left to follow")
        // Each post's middle, 5 mm up as made, brought onto the top.
        elements.forEach { assertEquals("26 mm", evaluation.links.elements.getValue(it).location[2]) }
    }

    /** [part] with the height of each post within [elements] linked to the plate's top, then the plate made 26 mm thick. */
    private fun postsLinked(part: Part, elements: List<ElementId>): Document {
        val anchor = plateTop(part)
        val posts = part.features.filter { it.element in elements }.map { it.id }
        val document = posts.fold(Document.of(part)) { linking, post ->
            linking.linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(post), listOf(HandleNames.DISTANCE)), anchor))
        }
        return document.updatingPart(part.id) { it.withParameter("thickness", "26 mm") }
    }

    @Test
    fun everyFeatureWithinAnElementItsLinksMakeAnewIsMadeInOneMoreRun() {
        val (part, elements) = row(8, placed = false)
        val (runs, evaluation) = runsOf(part, postsLinked(part, elements))
        assertEquals(2, runs, "one run finding them all, one with them made")
        assertEquals(8, evaluation.links.held.size, "the window has no link left to follow")
        part.features.filter { it.element in elements }.forEach { post ->
            assertEquals("26 mm", (evaluation.solved.getValue(post.id).definition as ExtrudeFeature).distance)
            assertEquals(26.0, evaluation.bodies.getValue(BodyId(post.id.value)).bounds.max.z, 1e-9, "its top on the plate's")
        }
    }

    @Test
    fun everyFaceItsMakerHoldsTheLinksPutElsewhereIsMadeInOneMoreRun() {
        var part = Part().withParameter("thickness", "20 mm")
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("1000 mm", "40 mm"), "thickness")).first
        val posts = (0 until 8).map { index ->
            val post =
                ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("${index * 20} mm", "0 mm", "0 mm"))
            part.adding("post $index", post).let { (with, id) ->
                part = with
                id
            }
        }
        val anchor = plateTop(part)
        val document = posts.fold(Document.of(part)) { linking, post ->
            val top = HandleOwner.Face(FaceReference("${post.value}.top"))
            linking.linkingSnap(SnapLink(SnappedHandle(part.id, top, listOf(HandleNames.LOCATION[2])), anchor))
        }.updatingPart(part.id) { it.withParameter("thickness", "26 mm") }
        val (runs, evaluation) = runsOf(part, document)
        assertEquals(2, runs, "one run finding them all, one with them made")
        assertEquals(8, evaluation.links.held.size, "the window has no link left to follow")
        posts.forEach { assertEquals(26.0, evaluation.bodies.getValue(BodyId(it.value)).bounds.max.z, 1e-9, "its top on the plate's") }
    }
}
