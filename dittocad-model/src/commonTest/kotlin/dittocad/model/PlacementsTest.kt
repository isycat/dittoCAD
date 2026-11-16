package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Placements (format 29, owner reports 185 and 208): a part and each element stand at an origin of their own, and
 * everything placed in them by its own numbers stands from there; what is outside stays where it is.
 */
class PlacementsTest {
    private val box = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")

    /**
     * A box in an element, the element moved to (20, 0, 5); a box of the part's own at the origin. The element keeps
     * its volumes apart, so each is measured on its own.
     */
    private fun moved(origin: List<String> = listOf("20 mm", "0 mm", "5 mm")): Pair<Part, ElementId> {
        val (withElement, element) = Part().addingElement("lug", joined = false)
        val part = withElement.adding("inside", box, element = element).first.adding("outside", box).first
        return part.copy(elements = part.elements.map { if (it.id == element) it.copy(origin = origin) else it }) to element
    }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun boundsOf(evaluation: Evaluation, name: String, part: Part) =
        evaluation.bodies.filterKeys { body -> part.features.first { it.name == name }.id == body.creator }.values.single().bounds

    @Test
    fun whatAnElementMakesStandsAtItsOriginAndTheRestStaysPut() {
        val (part, _) = moved()
        val evaluation = evaluate(part)
        assertEquals(Vec3(20.0, 0.0, 5.0), boundsOf(evaluation, "inside", part).min, "moved with its element")
        assertEquals(Vec3.ZERO, boundsOf(evaluation, "outside", part).min, "the part's own stays at the origin")
    }

    @Test
    fun anElementInsideAnotherStandsFromWhereThatOneStands() {
        val (part, outer) = moved()
        val (nested, inner) = part.addingElement("pin", outer, joined = false)
        val placed = nested.copy(
            elements = nested.elements.map {
                if (it.id ==
                    inner
                ) {
                    it.copy(origin = listOf("0 mm", "3 mm", "0 mm"))
                } else {
                    it
                }
            },
        )
            .adding("pin box", box, element = inner).first
        assertEquals(Vec3(20.0, 3.0, 5.0), boundsOf(evaluate(placed), "pin box", placed).min, "both origins, one on the other")
    }

    @Test
    fun aPartsOriginPlacesEverythingInIt() {
        val (part, _) = moved()
        val placed = part.copy(origin = listOf("0 mm", "0 mm", "100 mm"))
        val evaluation = evaluate(placed)
        assertEquals(Vec3(20.0, 0.0, 105.0), boundsOf(evaluation, "inside", placed).min)
        assertEquals(Vec3(0.0, 0.0, 100.0), boundsOf(evaluation, "outside", placed).min)
    }

    @Test
    fun constructionGeometryAndPrincipalPlanesInAnElementMoveWithIt() {
        val (part, element) = moved()
        val placed = part
            .adding("deck", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "4 mm"))), element = element)
            .first
        val deck = placed.features.last().id
        val evaluation = evaluate(placed)
        val plane = evaluation.datums[deck] as DatumGeometry.Plane
        assertEquals(Vec3(20.0, 0.0, 9.0), plane.frame.origin, "its plane 4 mm above the element's origin")
        // A box run up to the moved plane, from the element's own XY plane.
        val upTo = placed.adding(
            "to deck",
            ExtrudeFeature(ProfileDefinition.Rectangle("2 mm", "2 mm"), "1 mm", extent = Extent.UpTo(deck)),
            element = element,
        ).first
        val reached = boundsOf(evaluate(upTo), "to deck", upTo)
        assertEquals(5.0, reached.min.z, 1e-9, "from the element's XY plane")
        assertEquals(9.0, reached.max.z, 1e-9, "up to its plane")
    }

    @Test
    fun anOriginGivenByAParameterFollowsItAndABadOneIsAProblem() {
        val (part, _) = moved(listOf("lift", "0 mm", "0 mm"))
        val lifted = part.withParameter("lift", "7 mm")
        assertEquals(7.0, boundsOf(evaluate(lifted), "inside", lifted).min.x, 1e-9)
        val bad = moved(listOf("2 kg", "0 mm", "0 mm")).first
        val problems = Evaluator().evaluate(bad).problems
        assertTrue(problems.any { "origin x '2 kg' of lug" in it.message }, "named by the element: ${problems.map { it.message }}")
    }

    @Test
    fun aMovedElementsVolumeIsWhatTheFeaturesAroundItActOn() {
        val (part, _) = moved(listOf("5 mm", "0 mm", "0 mm"))
        // A cut at the part's origin through both boxes: the moved box loses only the part it overlaps.
        val cut = part.adding(
            "slot",
            ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "10 mm"), "10 mm", operation = Operation.Cut()),
        ).first
        val evaluation = evaluate(cut)
        assertEquals(Vec3(8.0, 0.0, 0.0), boundsOf(evaluation, "inside", cut).min, "cut where it now stands")
    }

    @Test
    fun placementsAreSavedAndReadBack() {
        val (part, _) = moved()
        val placed = part.copy(origin = listOf("1 mm", "2 mm", "3 mm"))
        assertEquals(placed, DocumentFormat.decode(DocumentFormat.encode(Document.of(placed))).parts.single())
    }
}
