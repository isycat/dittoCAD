package dittocad.model

import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.dissolving
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An element dissolved puts what it held in its place, each where it stood (regression case 248). */
class DissolveTest {
    private fun block(width: String) = ExtrudeFeature(ProfileDefinition.Rectangle(width, "10 mm"), "10 mm")

    /** An element at [origin] holding a block and an element at (0, 20, 0) holding another, beside a block of the part's own. */
    private fun nested(origin: List<String>): Part {
        val (withOuter, outer) = Part().adding("base", block("5 mm")).first.addingElement("outer")
        val (withInner, inner) = withOuter.addingElement("inner", outer)
        val placed = withInner.copy(
            elements = withInner.elements.map {
                when (it.id) {
                    outer -> it.copy(location = origin, priority = 2)
                    inner -> it.copy(location = listOf("0 mm", "20 mm", "0 mm"))
                    else -> it
                }
            },
        )
        return placed.adding("a", block("10 mm"), element = outer).first.adding("b", block("15 mm"), element = inner).first
    }

    private fun boxes(part: Part) = Evaluator().evaluate(part).let { evaluation ->
        assertEquals(emptyList(), evaluation.problems.map { it.message })
        evaluation.bodies.mapValues { (_, body) -> body.bounds }
    }

    @Test
    fun whatTheElementHeldGoesInItsPlaceWhereItStood() {
        for (origin in listOf(listOf("0 mm", "0 mm", "0 mm"), listOf("30 mm", "0 mm", "-5 mm"))) {
            val part = nested(origin)
            val dissolved = part.dissolving(ElementId("E1"))
            assertTrue(dissolved.elements.none { it.id == ElementId("E1") }, "the element is gone")
            assertNull(dissolved.element(ElementId("E2")).parent, "the element it held is the part's now")
            assertNull(dissolved.feature(FeatureId("F2")).element, "and so is the volume it held")
            assertEquals(boxes(part), boxes(dissolved), "everything stands where it stood, the element at $origin")
        }
    }

    @Test
    fun whatItHeldKeepsItsPlaceAmongWhatIsBesideIt() {
        val dissolved = nested(listOf("0 mm", "0 mm", "0 mm")).dissolving(ElementId("E1"))
        assertEquals(2, dissolved.feature(FeatureId("F2")).priority, "the element's priority, its own on top")
        assertEquals(2, dissolved.element(ElementId("E2")).priority)
        val moved = nested(listOf("30 mm", "0 mm", "-5 mm")).dissolving(ElementId("E1"))
        assertEquals(listOf("30 mm", "20 mm", "-5 mm"), moved.element(ElementId("E2")).location, "locations added exactly")
    }
}
