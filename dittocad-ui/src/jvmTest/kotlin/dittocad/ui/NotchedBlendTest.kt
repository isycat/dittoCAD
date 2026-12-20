package dittocad.ui

import dittocad.model.document.BlendShape
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The reference plate (report 280): a block with a half-round notch cut through one side, every top edge picked and
 * blended, the two short ones between the notch and the corners among them; then those two alone, blended again.
 */
class NotchedBlendTest {
    private fun notched(): Session {
        val part = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "20 mm")).first
            .adding(
                "notch",
                ExtrudeFeature(
                    ProfileDefinition.Circle("8 mm"),
                    "20 mm",
                    origin = listOf("70 mm", "20 mm", "0 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
        return Session(part, "notched")
    }

    private fun Session.topEdges(): List<EdgeKey> =
        Pickables(view.shown).edges.map { it.key }.filter { key -> key.faces.any { it.value == "F1.top" } }

    private fun Session.faces() = evaluation.solids.values.single().faces.size

    @Test
    fun everyTopEdgeIsBlendedTheShortOnesBesideTheNotchAmongThem() {
        BlendShape.entries.forEach { shape ->
            val session = notched()
            val edges = session.topEdges()
            assertEquals(6, edges.size, "four sides, two of them pieces the notch left, and the notch's arc")
            val before = session.faces()
            session.blend(Blended(edges), shape)
            assertEquals(emptyList(), session.evaluation.problems, "$shape: every edge found and blended")
            assertEquals(before + edges.size, session.faces(), "$shape: one new face for each edge")
        }
    }

    @Test
    fun theTwoShortEdgesBesideTheNotchAreBlendedOnTheirOwn() {
        val session = notched()
        val short = session.topEdges().filter { key -> key.faces.any { "#" in it.value } }
        assertEquals(2, short.size, "the two edges on the pieces of the side the notch split")
        val before = session.faces()
        session.blend(Blended(short), BlendShape.CHAMFER)
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals(before + 2, session.faces())
    }
}
