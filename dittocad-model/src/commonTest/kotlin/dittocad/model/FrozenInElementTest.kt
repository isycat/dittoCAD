package dittocad.model

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.model.document.BodyId
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.FixedPlane
import dittocad.model.document.Link
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.Upgrades
import dittocad.model.evaluation.dissolving
import dittocad.model.evaluation.unlinking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A plane frozen in numbers is kept in the coordinates of the element it stands in, as every other place is: moving the
 * element carries it and all built on it, unlinking keeps it where it lay, dissolving keeps it where it stands, and a
 * file from before, which kept it in the part's coordinates, builds where it did.
 */
class FrozenInElementTest {
    private val moved = listOf("10 mm", "-5 mm", "3 mm")
    private val turned = listOf("0 deg", "20 deg", "90 deg")

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    /** A 4 by 6 rectangle with its corner at (x, y). */
    private fun SketchDefinition.rectangle(x: Double, y: Double): SketchDefinition {
        var sketch = this
        val corners = listOf(x to y, x + 4 to y, x + 4 to y + 6, x to y + 6).map { (u, v) ->
            sketch.addingPoint(u, v).also { sketch = it.first }.second
        }
        corners.indices.forEach { i -> sketch = sketch.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.first }
        return sketch
    }

    /** Element E1, standing where [place] puts it, holding a sketch [drawn] and an extrusion of it 5 mm. */
    private fun holding(drawn: SketchDefinition, place: (Element) -> Element = { it }): Triple<Part, FeatureId, FeatureId> {
        val (held, element) = Part().addingElement("held")
        val (sketched, sketch) = held.adding("profile", SketchFeature(drawn), element = element)
        val (made, block) = sketched.adding("block", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "5 mm"), element = element)
        return Triple(made.copy(elements = made.elements.map(place)), sketch, block)
    }

    private val tilted = FixedPlane(listOf(5.0, 2.0, 1.0), listOf(0.0, 1.0, 0.0), listOf(1.0, 0.0, 0.0))

    private fun Element.placed() = copy(location = moved, rotation = turned)

    private fun Part.placedAgain() = copy(
        elements = elements.map {
            it.copy(location = listOf("-7 mm", "4 mm", "0 mm"), rotation = turned)
        },
    )

    private fun Part.bodyOf(feature: FeatureId): Body = evaluate(this).bodies.getValue(BodyId(feature.value))

    private fun Part.only(): Body = evaluate(this).bodies.values.single()

    private fun assertSameBounds(expected: Body, actual: Body, what: String) = assertTrue(
        expected.bounds.min.distanceTo(actual.bounds.min) <= 1e-9 && expected.bounds.max.distanceTo(actual.bounds.max) <= 1e-9,
        "$what: expected ${expected.bounds}, got ${actual.bounds}",
    )

    @Test
    fun aSketchOnAFrozenPlaneGoesWhereItsElementGoes() {
        val drawn = SketchDefinition(fixed = tilted).rectangle(1.0, 2.0)
        val (still, _, block) = holding(drawn)
        val (placed, _, _) = holding(drawn) { it.placed() }
        val carried = still.bodyOf(block).transformed(Locating.transformOf(placed.elements.single(), emptyMap()))
        assertSameBounds(carried, placed.bodyOf(block), "moved and turned with its element")
    }

    @Test
    fun aSketchUnlinkedFromAFaceInAMovedElementStaysWhereItLayAndGoesOnFollowingTheElement() {
        val (held, element) = Part().addingElement("held")
        val (based, base) = held.adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm"), element = element)
        val onTop = SketchDefinition(faceLink = FaceLink(BodyId(base.value), "${base.value}.top")).rectangle(1.0, 2.0)
        val (sketched, sketch) = based.adding("profile", SketchFeature(onTop), element = element)
        val (made, _) = sketched.adding("boss", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "5 mm"), element = element)
        val part = made.copy(elements = made.elements.map { it.placed() })
        val linked = part.only()
        val unlinked = assertNotNull(part.unlinking(sketch, Link.Face(onTop.faceLink!!), evaluate(part)))
        assertNotNull(unlinked.feature(sketch).definition.let { (it as SketchFeature).sketch.fixed }, "frozen where the face lay")
        assertSameBounds(linked, unlinked.only(), "unlinked, where it lay")
        val again = unlinked.placedAgain()
        val carried = unlinked.copy(elements = unlinked.elements.map { it.copy(location = AT_ORIGIN_MM, rotation = UNTURNED_DEG) })
            .only().transformed(Locating.transformOf(again.elements.single(), emptyMap()))
        assertSameBounds(carried, again.only(), "the frozen sketch went with its element")
    }

    @Test
    fun dissolvingAMovedElementLeavesAFrozenSketchWhereItStands() {
        val drawn = SketchDefinition(fixed = tilted).rectangle(1.0, 2.0)
        val (placed, _, block) = holding(drawn) { it.copy(location = moved) }
        val before = placed.bodyOf(block)
        val dissolved = placed.dissolving(ElementId("E1"))
        assertEquals(emptyList(), dissolved.elements)
        assertSameBounds(before, dissolved.bodyOf(block), "where it stood")
    }

    @Test
    fun aFileFromBeforeKeepingAFrozenPlaneInThePartsCoordinatesBuildsWhereItDid() {
        val drawn = SketchDefinition(fixed = tilted).rectangle(1.0, 2.0)
        // Read before 137, the frozen plane stood where the part's coordinates put it, whatever its element's place.
        val (asItWas, _, block) = holding(drawn)
        val (old, _, _) = holding(drawn) { it.placed() }
        val upgraded = Upgrades.of(old, evaluate(old), FROM_BEFORE)
        assertSameBounds(asItWas.bodyOf(block), upgraded.bodyOf(block), "where it was built")
    }

    private companion object {
        const val FROM_BEFORE = 136
        val AT_ORIGIN_MM = listOf("0 mm", "0 mm", "0 mm")
        val UNTURNED_DEG = listOf("0 deg", "0 deg", "0 deg")
    }
}
