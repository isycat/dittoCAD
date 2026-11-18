package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.TurnAxis
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Format 115 (owner report 616): a face turn folded into what made the face is made with it, and the file keeps it. */
class FaceTurnsFoldedFormatTest {
    @Test
    fun aFoldedTurnIsMadeWithItsFeatureAndKeptInTheFile() {
        val (made, id) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm"))
        val turn = FaceTurnFeature(FaceReference("$id.top"), TurnAxis.Fixed(listOf(0.0, 0.0, 10.0), listOf(1.0, 0.0, 0.0)), "5 deg")
        val turned = made.updating(id) { it.copy(faceTurns = listOf(turn)) }
        val before = Evaluator().evaluate(made).bodies.values.single().bounds
        val after = Evaluator().evaluate(turned)
        assertEquals(emptyList(), after.problems)
        assertTrue(after.bodies.values.single().bounds != before, "the top turned")
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(turned)))
        assertEquals(listOf(turn), read.parts.single().feature(id).faceTurns)
    }

    /** Report 616: Turn, Turn 2 and Turn 3 of one face in a file written before, folded into the plate as it is read. */
    @Test
    fun turnsWrittenAsElementsBeforeAreFoldedAsTheFileIsRead() {
        val (made, id) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm"))
        fun turn(x: Double, y: Double, angle: String) =
            FaceTurnFeature(FaceReference("$id.top"), TurnAxis.Fixed(listOf(20.0, 10.0, 10.0), listOf(x, y, 0.0)), angle)
        val old = made.adding("Turn", turn(1.0, 0.0, "4 deg")).first
            .adding("Turn 2", turn(0.0, 1.0, "3 deg")).first
            .adding("Turn 3", turn(1.0, 0.0, "-2 deg")).first
        val written = DocumentFormat.encode(Document.of(old)).replace("\"version\": ${Document.VERSION}", "\"version\": 115")
        val read = DocumentFormat.decode(written).parts.single()
        assertEquals(listOf(id), read.features.map { it.id }, "no Turn element")
        assertEquals(3, read.feature(id).faceTurns.size)
        val (was, now) = Evaluator().evaluate(old).bodies.values.single() to Evaluator().evaluate(read).bodies.values.single()
        assertTrue((was.bounds.min - now.bounds.min).length < 1e-9 && (was.bounds.max - now.bounds.max).length < 1e-9, "as it lay")
    }
}
