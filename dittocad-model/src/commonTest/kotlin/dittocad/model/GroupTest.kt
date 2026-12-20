package dittocad.model

import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Members
import dittocad.model.evaluation.grouping
import dittocad.model.evaluation.ungrouping
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Grouping and ungrouping keep everything where it stood, and every member's id, so nothing that names it breaks (regression case 323). */
class GroupTest {
    private fun block(width: String) = ExtrudeFeature(ProfileDefinition.Rectangle(width, "10 mm"), "10 mm")

    /**
     * A block of the part's own (F1), an element E1 at (30, 0, -5) holding a block (F2) and an element E2 at (0, 20, 0)
     * holding another (F3), and an element E3 at (0, -40, 0) holding a fourth (F4).
     */
    private fun nested(): Part {
        val (withOuter, outer) = Part().adding("base", block("5 mm")).first.addingElement("outer")
        val (withInner, inner) = withOuter.addingElement("inner", outer)
        val (withApart, apart) = withInner.addingElement("apart")
        val placed = withApart.copy(
            elements = withApart.elements.map {
                when (it.id) {
                    outer -> it.copy(location = listOf("30 mm", "0 mm", "-5 mm"), priority = 2)
                    inner -> it.copy(location = listOf("0 mm", "20 mm", "0 mm"))
                    apart -> it.copy(location = listOf("0 mm", "-40 mm", "0 mm"))
                    else -> it
                }
            },
        )
        return placed.adding("a", block("10 mm"), element = outer).first.adding("b", block("15 mm"), element = inner).first
            .adding("c", block("20 mm"), element = apart).first
    }

    private fun boxes(part: Part) = Evaluator().evaluate(part).let { evaluation ->
        assertEquals(emptyList(), evaluation.problems.map { it.message })
        evaluation.bodies.mapValues { (_, body) -> body.bounds }
    }

    @Test
    fun aSketchOnlyTheMembersUseGoesWithThemAndOneUsedElsewhereStays() {
        val (sketched, shared) = Part().adding("shared", SketchFeature(SketchDefinition()))
        val (alone, own) = sketched.adding("own", SketchFeature(SketchDefinition()))
        val (one, first) = alone.adding("first", ExtrudeFeature(ProfileDefinition.Sketched(own), "5 mm"))
        val (two, second) = one.adding("second", ExtrudeFeature(ProfileDefinition.Sketched(shared), "5 mm"))
        val (part, _) = two.adding("third", ExtrudeFeature(ProfileDefinition.Sketched(shared), "8 mm"))
        val (grouped, group) = part.grouping(Members(features = setOf(first, second)), "group")
        assertEquals(group, grouped.feature(own).element, "read by a member alone, it goes in with it")
        assertNull(grouped.feature(shared).element, "read by one outside too, it stays where it is, linked")
    }

    @Test
    fun volumesUnderDifferentElementsGroupWhereTheyStood() {
        val part = nested()
        val (grouped, group) = part.grouping(Members(features = setOf(FeatureId("F3"), FeatureId("F4"))), "group")
        assertNull(grouped.element(group).parent, "made in the part, which holds both")
        assertEquals(group, grouped.feature(FeatureId("F3")).element)
        assertEquals(group, grouped.feature(FeatureId("F4")).element)
        assertEquals(boxes(part), boxes(grouped), "everything stands where it stood")
    }

    @Test
    fun aGroupIsMadeInTheInnermostElementHoldingEveryMember() {
        val part = nested()
        val (grouped, group) = part.grouping(Members(elements = setOf(ElementId("E2")), features = setOf(FeatureId("F2"))), "group")
        assertEquals(ElementId("E1"), grouped.element(group).parent)
        assertEquals(group, grouped.element(ElementId("E2")).parent)
        assertEquals(boxes(part), boxes(grouped))
    }

    @Test
    fun aMemberInsideAnotherGoesWithIt() {
        val part = nested()
        val (grouped, group) = part.grouping(Members(elements = setOf(ElementId("E1")), features = setOf(FeatureId("F3"))), "group")
        assertEquals(group, grouped.element(ElementId("E1")).parent)
        assertEquals(ElementId("E2"), grouped.feature(FeatureId("F3")).element, "it stays in the element it is in")
    }

    @Test
    fun ungroupingDissolvesElementsAndCarriesVolumesOut() {
        val part = nested()
        val (out, came) = part.ungrouping(Members(elements = setOf(ElementId("E3")), features = setOf(FeatureId("F3"), FeatureId("F1"))))
        assertEquals(null, out.elements.firstOrNull { it.id == ElementId("E3") }, "the element is dissolved")
        assertNull(out.feature(FeatureId("F4")).element, "what it held is the part's")
        assertEquals(ElementId("E1"), out.feature(FeatureId("F3")).element, "a volume goes one element out")
        assertNull(out.feature(FeatureId("F1")).element, "the part's own volume stays")
        assertEquals(setOf(FeatureId("F3"), FeatureId("F4")), came.features)
        assertEquals(boxes(part), boxes(out))
    }

    @Test
    fun groupingThenUngroupingGivesThePartBack() {
        val part = nested()
        val (grouped, group) = part.grouping(Members(features = setOf(FeatureId("F2"), FeatureId("F4"))), "group")
        val (back, _) = grouped.ungrouping(Members(elements = setOf(group)))
        assertEquals(boxes(part), boxes(back))
        assertEquals(part.elements.map { it.id }.toSet() - emptySet(), back.elements.map { it.id }.toSet())
    }
}
