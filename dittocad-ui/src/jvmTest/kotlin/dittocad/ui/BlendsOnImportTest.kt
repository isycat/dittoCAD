package dittocad.ui

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A STEP file opened shows its solids as read at once, and its fillets and chamfers become Fillets and Chamfers beside
 * the engine, as part of opening it: nothing to undo, nothing to save. Where the user changed the document first, it is
 * left as they made it.
 */
class BlendsOnImportTest {
    private val rounded = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        .adding("round", BlendFeature((0..3).map { EdgeReference(FaceReference("F1.side$it"), FaceReference("F1.top")) }, "3 mm")).first

    private fun opened(): Session {
        val body = Evaluator().evaluate(rounded).bodies.values.single()
        val step = StepExport.write("block", listOf(StepSolid("block", body)), "")
        return Session(StepDocuments.read(step, "block.step", asDocument = false).document, "block")
    }

    @Test
    fun aFileOpenedHasItsFilletsAsFilletsWithNothingToUndoOrSave() {
        val session = opened()
        assertEquals(1, session.part.features.size, "as read")
        session.blendsAsFeatures {}
        assertEquals(listOf("block", "Fillet"), session.part.features.map { it.name })
        assertIs<BlendFeature>(session.part.features.last().definition)
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertFalse(session.dirty, "nothing to save")
        assertFalse(session.canUndo, "nothing to undo")
    }

    @Test
    fun aDocumentChangedBeforeTheFilletsAreFoundIsLeftAsChanged() {
        val read = opened().document
        lateinit var late: Session
        val changing = object : Evaluations by EvaluateNow {
            override fun <T : Any> runAside(work: () -> T, done: (T) -> Unit) {
                val found = work()
                late.change(late.part.copy(name = "renamed"))
                done(found)
            }
        }
        late = Session(read, "block", evaluations = changing)
        late.blendsAsFeatures {}
        assertEquals(1, late.part.features.size, "left as the user changed it")
        assertEquals("renamed", late.part.name)
    }

    @Test
    fun aDocumentSavedBeforeOpensWithItsFileFilletsAsFillets() {
        val text = DocumentFormat.encode(opened().document).replace("\"version\": ${Document.VERSION}", "\"version\": 134")
        val session = Session(DocumentFormat.decode(text), "old")
        assertEquals(listOf("block", "Fillet"), session.part.features.map { it.name })
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertFalse(session.dirty, "nothing to save")
        assertFalse(session.canUndo, "nothing to undo")
    }

    @Test
    fun aDocumentSavedWithFilletsAsFilletsOpensWithItsFileChamfersAsChamfers() {
        val corner = listOf(EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1")))
        val chamfered = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
            .adding("cut", BlendFeature(corner, "2 mm", BlendShape.CHAMFER)).first
        val body = Evaluator().evaluate(chamfered).bodies.values.single()
        val step = StepExport.write("block", listOf(StepSolid("block", body)), "")
        val read = StepDocuments.read(step, "block.step", asDocument = false).document
        val text = DocumentFormat.encode(read).replace("\"version\": ${Document.VERSION}", "\"version\": 135")
        val session = Session(DocumentFormat.decode(text), "old")
        assertEquals(listOf("block", "Chamfer"), session.part.features.map { it.name })
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        assertFalse(session.dirty, "nothing to save")
    }

    @Test
    fun aDocumentSavedNowOpensAsSaved() {
        val session = Session(DocumentFormat.decode(DocumentFormat.encode(opened().document)), "now")
        assertEquals(listOf("block"), session.part.features.map { it.name })
    }
}
