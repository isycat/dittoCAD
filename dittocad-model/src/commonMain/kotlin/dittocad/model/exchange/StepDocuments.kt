package dittocad.model.exchange

import dittocad.exchange.step.Embedded
import dittocad.exchange.step.EmbeddedDocument
import dittocad.exchange.step.StepException
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator

/** A document opened from a STEP file, and what the user should know about how it was read, if anything. */
class OpenedStep(val document: Document, val notice: String? = null, val embedded: Boolean = false)

/**
 * Documents as STEP files and back. A plain `.step` holds every volume as a solid with its faces' names, for any CAD
 * system; a `.stepx` is the same file with the document embedded ([EmbeddedDocument]), which opens as the document
 * while its geometry is the one it was written with.
 */
object StepDocuments {
    /**
     * [document] as a STEP file titled [title], stamped [timestamp], with the document embedded when [embed]: each part
     * evaluated by [evaluator], every volume a solid named for what made it; a document of several parts an assembly of
     * them, each part a product of its own.
     */
    fun write(document: Document, title: String, evaluator: Evaluator, timestamp: String, embed: Boolean): String {
        val parts = document.parts.map { part ->
            StepPart(
                part.name,
                evaluator.evaluate(document, part.id).bodies.entries.sortedBy {
                    it.key
                }.map { (id, body) -> StepSolid(nameOf(part, id), body) },
            )
        }.filter { it.solids.isNotEmpty() }
        if (parts.isEmpty()) throw StepException("$title has no volume to write")
        val embedded = if (embed) DocumentFormat.encode(document) else null
        // A document of several parts is an assembly of them, each a product of its own, as other systems hold parts.
        return if (document.parts.size > 1) {
            StepExport.writeAssembly(title, parts, timestamp, document = embedded)
        } else {
            StepExport.write(title, parts.single().solids, timestamp, document = embedded)
        }
    }

    /**
     * The document a STEP file read as [file] holds: the one embedded in it while its geometry is unchanged, or else a
     * new document of one part importing its solids, saying why an embedded document was set aside.
     */
    fun read(text: String, file: String): OpenedStep {
        val parsed = StepFile.parse(text)
        val notice = when (val embedded = EmbeddedDocument.read(parsed)) {
            is Embedded.Current -> return OpenedStep(DocumentFormat.decode(embedded.document), embedded = true)
            Embedded.Changed ->
                "$file opened as its geometry and names: the dittoCAD document in it was set aside, because its solids or their " +
                    "names changed after dittoCAD wrote it, as when another program saves the file again"
            null -> null
        }
        // Read now, so a file that cannot be read says why as it opens rather than as a failed feature.
        StepImport.read(text)
        val name = file.substringBeforeLast('.')
        val (part, _) = Part(name = name).adding(name, FeatureDefinition.Imported(file, text))
        return OpenedStep(Document.of(part), notice)
    }

    /** A volume's name: the name its code or file gives it, or else the name of the feature that made it. */
    private fun nameOf(part: Part, body: BodyId): String =
        body.value.substringAfter('/', "").ifEmpty { part.features.firstOrNull { it.id == body.creator }?.name ?: body.value }
}
