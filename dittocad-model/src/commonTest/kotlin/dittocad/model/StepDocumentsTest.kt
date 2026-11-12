package dittocad.model

import dittocad.exchange.step.StepException
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A document written as STEP opens again: as its geometry and names from a plain file, as itself from a `.stepx`. */
class StepDocumentsTest {
    private val document = Document.of(
        Part(name = "Bracket")
            .adding("Plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "6 mm")).first
            .adding("Hole", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "6 mm", operation = Operation.Cut())).first
            .adding(
                "Peg",
                ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "8 mm"), "20 mm", origin = listOf("50 mm", "0 mm", "0 mm")),
            ).first,
    )

    private val evaluator = Evaluator()

    private fun volumes(document: Document) = evaluator.evaluate(document, document.parts.single().id).bodies.values.map {
        MassProperties.of(it).volume
    }

    @Test
    fun aPlainFileOpensAsItsSolidsImported() {
        val text = StepDocuments.write(document, "Bracket", evaluator, "2026-11-10T00:00:00Z", embed = false)
        val opened = StepDocuments.read(text, "Bracket.step")
        assertNull(opened.notice)
        val part = opened.document.parts.single()
        assertEquals(listOf("Plate", "Peg"), part.features.map { it.name }, "a feature for each solid, named as the file names it")
        assertEquals("Bracket", part.elements.single().name, "held in an element named after the file")
        assertTrue(part.features.all { (it.definition as ImportedFeature).file == "Bracket.step" })
        val evaluation = evaluator.evaluate(opened.document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(part.features.map { BodyId.of(it.id) }, evaluation.bodies.keys.toList(), "each the volume of its own feature")
        assertEquals(volumes(document).sorted(), volumes(opened.document).sorted())
        evaluation.bodies.forEach { (body, solid) ->
            val faces = solid.faces.map { it.name.value }
            assertTrue(faces.all { it.startsWith("${body.value}/F") }, "the file's face names under the feature's own: $faces")
        }
        assertEquals(opened.document, DocumentFormat.decode(DocumentFormat.encode(opened.document)), "the import is kept as read")
    }

    /** A document of two parts is written as an assembly of them; read as plain STEP, each volume is named by its part. */
    @Test
    fun aDocumentOfTwoPartsIsAnAssembly() {
        val (pair, lid) = document.addingPart("Lid")
        val two = pair.updatingPart(lid) {
            it.adding("Cap", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "3 mm")).first
        }
        val text = StepDocuments.write(two, "Kit", evaluator, "2026-11-10T00:00:00Z", embed = false)
        assertTrue("NEXT_ASSEMBLY_USAGE_OCCURRENCE" in text)
        val opened = StepDocuments.read(text, "Kit.step")
        val evaluation = evaluator.evaluate(opened.document, opened.document.parts.single().id)
        val names = opened.document.parts.single().features.map { it.name }
        assertEquals(listOf("Plate", "Peg", "Lid"), names, "a part of one solid by its use")
        assertEquals(3, evaluation.bodies.size)
        assertEquals(emptyList(), evaluation.problems)
    }

    @Test
    fun aStepxOpensAsTheDocumentItself() {
        val opened = StepDocuments.read(
            StepDocuments.write(document, "Bracket", evaluator, "2026-11-10T00:00:00Z", embed = true),
            "Bracket.stepx",
        )
        assertEquals(document, opened.document)
        assertTrue(opened.embedded)
        assertNull(opened.notice)
    }

    @Test
    fun aStepxAnotherToolChangedOpensAsItsGeometryAndSaysWhy() {
        val text = StepDocuments.write(document, "Bracket", evaluator, "2026-11-10T00:00:00Z", embed = true)
        val renamed = text.replaceFirst("'Peg'", "'Pin'")
        check(renamed != text)
        val opened = StepDocuments.read(renamed, "Bracket.stepx")
        assertNotNull(opened.notice)
        assertTrue("set aside" in opened.notice.orEmpty())
        assertEquals(false, opened.embedded)
        assertTrue(opened.document.parts.single().features.all { it.definition is ImportedFeature })
    }

    @Test
    fun anUnreadableImportIsAProblemOnItsFeature() {
        val (part, id) = Part().adding("Broken", ImportedFeature("broken.step", "ISO-10303-21;\nHEADER;"))
        val outcome = evaluator.evaluate(part).outcomes[id]
        assertTrue(outcome is FeatureOutcome.Failed && outcome.problem.message.startsWith("broken.step could not be read: "), "$outcome")
    }

    @Test
    fun aDocumentWithoutVolumesHasNothingToWrite() {
        val failure =
            assertFailsWith<StepException> {
                StepDocuments.write(Document.of(Part()), "Empty", evaluator, "2026-11-10T00:00:00Z", embed = false)
            }
        assertEquals("Empty has no volume to write", failure.message)
    }
}
