package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.solvedAs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * An element within another, its location linked to a place outside both, is placed where the link puts it in one
 * evaluation, its location written where the element holding it stands, as it is for an element of the part's own:
 * one with a place of its own, and one standing as it was made, given the middle of what it holds for its origin first.
 */
class NestedElementLinksTest {
    private val plate = FeatureId("F1")
    private val post = FeatureId("F2")

    /**
     * The plate, an element standing 3 mm up, and within it an element holding a post 10 mm square drawn at (-30, 0, 0),
     * standing at [location] from [origin] where the outer one stands: the part and the inner element.
     */
    private fun nested(location: List<String>, origin: List<String>): Pair<Part, ElementId> {
        val (withOuter, outer) = Part().withParameter("thickness", "20 mm")
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
            .addingElement("outer")
        val (withInner, inner) = withOuter.addingElement("inner", parent = outer)
        val placed = withInner.copy(
            elements = withInner.elements.map {
                when (it.id) {
                    outer -> it.copy(location = listOf("0 mm", "0 mm", "3 mm"))
                    inner -> it.copy(location = location, origin = origin)
                    else -> it
                }
            },
        )
        val square = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm"))
        return placed.adding("post", square, element = inner).first to inner
    }

    /** [part] with [element]'s location along Z linked to the plate's top, then the plate made 26 mm thick. */
    private fun linked(part: Part, element: ElementId): Document {
        val evaluation = Evaluator().evaluate(part)
        val solid = evaluation.bodies.getValue(BodyId(plate.value))
        val top = solid.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.99 }
        val middle = (solid.bounds.min + solid.bounds.max) * 0.5
        val anchor =
            assertIs<Anchor.OnFace>(facePointAt(part.id, BodyId(plate.value), top, middle.copy(z = solid.bounds.max.z), evaluation.bodies))
        val handle = SnappedHandle(part.id, HandleOwner.Element(element), listOf(HandleNames.LOCATION[2]))
        return Document.of(part).linkingSnap(SnapLink(handle, anchor)).updatingPart(part.id) { it.withParameter("thickness", "26 mm") }
    }

    private fun footOf(evaluation: dittocad.model.evaluation.Evaluation) = evaluation.bodies.getValue(BodyId(post.value)).bounds.min.z

    @Test
    fun anElementWithinAnotherLinkedToThePlatesTopBringsWhatItHoldsThereInOneEvaluation() {
        val (part, inner) = nested(listOf("-30 mm", "0 mm", "5 mm"), listOf("-30 mm", "0 mm", "0 mm"))
        val document = linked(part, inner)
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        assertEquals(26.0, footOf(evaluation), 1e-9, "the post's foot on the plate's top")
        assertEquals(listOf("-30 mm", "0 mm", "23 mm"), evaluation.links.elements.getValue(inner).location, "where the outer one stands")
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun anElementWithinAnotherStandingAsItWasMadeIsGivenItsMiddleAndBroughtToItsPlaceInOneEvaluation() {
        val (part, inner) = nested(listOf("0 mm", "0 mm", "0 mm"), listOf("0 mm", "0 mm", "0 mm"))
        val document = linked(part, inner)
        val evaluation = Evaluator().evaluate(document, document.parts.single().id)
        // What it holds stands from (-30, 0, 3) 10 mm each way: its middle, (-25, 5, 5) where the outer one stands, brought onto the top.
        val placed = evaluation.links.elements.getValue(inner)
        assertEquals(listOf("-25 mm", "5 mm", "5 mm"), placed.origin, "its middle its own origin")
        assertEquals(listOf("-25 mm", "5 mm", "23 mm"), placed.location)
        assertEquals(21.0, footOf(evaluation), 1e-9)
        assertEquals(1, evaluation.links.held.size, "the window has no link left to follow")
    }

    @Test
    fun anElementWithinAnotherKeptFromTheCachesStillHoldsItsLink() {
        val (part, inner) = nested(listOf("-30 mm", "0 mm", "5 mm"), listOf("-30 mm", "0 mm", "0 mm"))
        val document = linked(part, inner)
        val evaluator = Evaluator()
        val solved = document.parts.single().solvedAs(evaluator.evaluate(document, part.id))
        val again = evaluator.evaluate(document.updatingPart(part.id) { solved }, part.id)
        assertEquals(26.0, footOf(again), 1e-9)
        assertEquals(1, again.links.held.size, "held where it stands, from the caches")
    }
}
