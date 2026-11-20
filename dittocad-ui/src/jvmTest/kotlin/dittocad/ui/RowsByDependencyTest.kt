package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Report 458.
 * Every row of a level is listed by what it builds on and what builds on it, a sketch as any other, and goes beside any
 * row it is dropped beside, as a sibling, unless that would put it before what it builds on or after what builds on it.
 */
class RowsByDependencyTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")

    private fun sketch(plane: SketchPlane = SketchPlane.XY) = SketchFeature(SketchDefinition(plane))

    private fun Session.names(scope: dittocad.model.document.ElementId?) =
        listed(scope).map { row -> (row as? Selection.Feature)?.let { part.feature(it.id).name } ?: "$row" }

    /** Two sketches in one element, side by side: each drops beside the other as a sibling, never into it. */
    @Test
    fun sketchesReorderBesideEachOtherAsSiblings() {
        val (holding, element) = Part().addingElement("element")
        val part = holding.adding("sketch", sketch(), element = element).first
            .adding("sketch 2", sketch(SketchPlane.XZ), element = element).first
            .adding("plate", block, element = element).first
        val session = Session(part, "rows")
        assertEquals(listOf("sketch", "sketch 2", "plate"), session.names(element))
        val (first, second, plate) = session.listed(element)
        val above = assertIs<RowPlace.To>(session.place(second, Drop.Beside(first, after = false)))
        session.change(above.part)
        assertEquals(listOf("sketch 2", "sketch", "plate"), session.names(element))
        assertEquals(
            setOf(null),
            session.part.features.map {
                (it.definition as? SketchFeature)?.sketch?.parent
            }.toSet(),
            "none inside another",
        )
        // Beside a volume as well, and back up, as any row goes.
        session.change(assertIs<RowPlace.To>(session.place(second, Drop.Beside(plate, after = true))).part)
        assertEquals(listOf("sketch", "plate", "sketch 2"), session.names(element))
        session.change(assertIs<RowPlace.To>(session.place(plate, Drop.Beside(first, after = false))).part)
        assertEquals(listOf("plate", "sketch", "sketch 2"), session.names(element))
    }

    /** A sketch stands before what sweeps it, and cannot be dropped after it, nor that before it: why is said. */
    @Test
    fun aSketchStandsBeforeWhatBuildsOnItAndSaysWhyItCannotGoAfter() {
        val (withSketch, drawn) = Part().adding("profile", sketch())
        val part = withSketch.adding("plate", block).first
            .adding("boss", ExtrudeFeature(ProfileDefinition.Sketched(drawn), "5 mm")).first
            .adding("loose", sketch(SketchPlane.YZ)).first
        val session = Session(part, "rows")
        assertEquals(listOf("profile", "plate", "boss", "loose"), session.names(null), "each sketch where it was made, before the boss")
        val (profile, _, boss) = session.listed(null)
        val held = assertIs<RowPlace.Held>(session.place(profile, Drop.Beside(boss, after = true)))
        assertEquals("\"boss\" builds on \"profile\", so it comes after it", held.why)
        val back = assertIs<RowPlace.Held>(session.place(boss, Drop.Beside(profile, after = false)))
        assertEquals("\"boss\" comes after \"profile\", which it builds on", back.why)
    }

    /**
     * A sketch on a face of a block inside a composite is made in the block's element, and listed after the block; the
     * other block stands apart, so Combine children leaves the block a volume of its own there.
     */
    @Test
    fun aSketchOnAFaceStandsWithWhatMadeTheFace() {
        val (one, outer) = Part().addingElement("outer")
        val (two, inner) = one.addingElement("inner", outer)
        val apart = block.copy(distance = "4 mm", origin = listOf("40 mm", "0 mm", "0 mm"))
        val part = two.adding("block", block, element = inner).first.adding("other", apart, element = inner).first
        val session = Session(part, "rows")
        session.newSketch(faceLink = FaceLink(BodyId("F1"), "F1.top"))
        val made = session.part.features.last()
        assertEquals(inner, made.element, "in the element holding the block")
        assertEquals(null, session.view.editing, "nothing opened round it")
        val names = session.names(inner)
        assertEquals(names.indexOf("block") + 1, names.indexOf(made.name), "right after the block: $names")
    }
}
