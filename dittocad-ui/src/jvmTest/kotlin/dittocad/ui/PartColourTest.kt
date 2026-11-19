package dittocad.ui

import dittocad.exchange.step.Colour
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Rgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * Report 511: a part uses its default colour, except where a colour is set, outside its own editing context.
 */
class PartColourTest {
    private val red = Rgb(255, 0, 0)

    /** Part 1: two blocks, the second painted red; Part 2: two blocks. */
    private val session = Session(
        Document().updatingPart(PartId("P1")) { part ->
            part.adding("one", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
                .adding(
                    "two",
                    ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("20 mm", "0 mm", "0 mm")),
                ).first
                .adding(
                    "painted",
                    ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("40 mm", "0 mm", "0 mm")),
                ).first
                .let { it.updating(FeatureId("F3")) { feature -> feature.copy(material = Material(Colour(255, 0, 0))) } }
        }.addingPart("Other").let { (document, other) ->
            document.updatingPart(other) { part ->
                part.adding("a", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
                    .adding(
                        "b",
                        ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("0 mm", "20 mm", "0 mm")),
                    ).first
            }
        },
        "colours",
    )

    private fun colours(part: String) = session.view.shown.bodies.filter {
        session.view.drawing.partOf(it.id).value == part
    }.map { it.color }

    @Test
    fun outsideItsEditingContextAPartIsDrawnInItsOwnColourButWhatWasPainted() {
        val inside = colours("P1")
        assertEquals(inside[0], inside[1], "in its own context too, each unpainted volume inherits the part's colour")
        assertEquals(red, inside[2], "what was painted keeps its colour")
        val other = colours("P2")
        assertEquals(1, other.toSet().size, "the other part, not being edited, is one colour: $other")
        session.view.enterPart(null)
        val whole = colours("P1")
        assertEquals(whole[0], whole[1], "looked at whole, the part is one colour")
        assertEquals(red, whole[2], "but what was painted keeps its colour")
        assertNotEquals(whole[0], colours("P2")[0], "parts side by side tell apart")
    }
}
