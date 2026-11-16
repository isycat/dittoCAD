package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Report 509: text in a sketch stays text, and its letters are regions a sweep makes solid. */
class SketchTextTest {
    private fun written(text: String, note: Boolean = false): Part {
        val (withAnchor, anchor) = SketchDefinition().addingPoint(10.0, 5.0)
        val (sketch, id) = withAnchor.addingText(anchor, text, "10 mm")
        val shown = sketch.copy(texts = sketch.texts.map { if (it.id == id) it.copy(note = note) else it })
        return Part().adding("label", SketchFeature(shown)).first
    }

    @Test
    fun eachLetterIsARegionWithItsHoles() {
        val evaluation = Evaluator().evaluate(written("AB"))
        assertEquals(emptyList(), evaluation.problems)
        val regions = evaluation.sketches.values.single().regions.orNull().orEmpty()
        assertEquals(2, regions.size, "one region a letter: ${regions.map { it.name }}")
        assertEquals(listOf(1, 2), regions.map { it.profile.holes.size }, "A has one hole, B two")
    }

    @Test
    fun aNoteBoundsNothing() {
        val evaluation = Evaluator().evaluate(written("AB", note = true))
        assertTrue(evaluation.sketches.values.single().regions.orNull().orEmpty().isEmpty())
    }

    @Test
    fun textSweepsIntoSolidLettersAsTallAsAsked() {
        val (part, sketch) = written("HI").let { it to it.features.single().id }
        val document = part.adding("raised", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "2 mm")).first
        val evaluation = Evaluator().evaluate(document)
        assertEquals(emptyList(), evaluation.problems)
        val body = evaluation.bodies.values.single()
        assertTrue(MassProperties.of(body).volume > 0.0)
        assertTrue(kotlin.math.abs(body.bounds.max.y - body.bounds.min.y - 10.0) < 0.2, "capitals 10 mm tall: ${body.bounds}")
        assertTrue(kotlin.math.abs(body.bounds.min.y - 5.0) < 0.2, "standing on the anchor's line: ${body.bounds}")
    }
}
