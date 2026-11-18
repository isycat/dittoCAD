package dittocad.ui

import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Isolated view on anything that makes or changes geometry shows it, never an empty view nor nothing done (owner): a
 * cut, a fillet, a face move and a pattern of cuts show the volume they changed, and an element of cuts that cut
 * nothing in its reach shows its cut's tool, see-through.
 */
class IsolateKindsTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "8 mm")
    private val hole =
        ExtrudeFeature(ProfileDefinition.Circle("3 mm"), "-8 mm", origin = listOf("10 mm", "10 mm", "8 mm"), operation = Operation.Cut())

    private fun session(): Session {
        val (withCuts, cuts) = Part().addingElement("cuts")
        val (holed, cut) = withCuts.adding("plate", plate).first.adding("hole", hole).first.let { it to it.features.last().id }
        val part = holed
            .adding("holes", PatternFeature(cut, Placement.Along(Axis.X, "8 mm"), "3", Operation.Cut())).first
            .adding("taller", FaceMoveFeature(FaceReference("F1.top"), "5 mm")).first
            .adding(
                "round",
                BlendFeature(listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1"))), "2 mm", BlendShape.FILLET),
            ).first
            .adding("slot", hole.copy(origin = listOf("50 mm", "30 mm", "8 mm")), element = cuts).first
        return Session(part, "isolating")
    }

    @Test
    fun eachKindIsolatedShowsWhatItMadeOrChanged() {
        val session = session()
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        session.part.features.filter { it.element == null }.forEach { feature ->
            val picked = Selection.Feature(feature.id)
            session.view.select(picked)
            val shown = session.view.shownBy(picked)
            assertTrue(shown.isolates, "${feature.name} offers isolated view")
            session.view.isolate(shown)
            assertEquals(
                setOf(BodyId("F1")),
                session.view.shown.bodies.filterNot {
                    toolOf(it.id) != null
                }.map { BodyId(it.id) }.toSet(),
                feature.name,
            )
            session.view.stopIsolating()
        }
    }

    @Test
    fun anElementOfCutsThatCutNothingShowsItsToolSeeThrough() {
        val session = session()
        val cuts = session.part.elements.single().id
        val picked = Selection.Element(cuts)
        session.view.select(picked)
        val shown = session.view.shownBy(picked)
        assertTrue(shown.isEmpty() && shown.isolates, "nothing of its own to hide, but its tool to show")
        session.view.isolate(shown)
        assertEquals(setOf(BodyId("F1")), session.view.hidden, "the plate it does not reach hidden")
        assertTrue(session.view.shown.bodies.any { toolOf(it.id) != null }, "its cut's tool drawn")
        session.view.isolate(shown)
        assertEquals(emptySet(), session.view.hidden, "isolated again, back to the view as it was")
    }
}
