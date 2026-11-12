package dittocad.model.exchange

import dittocad.exchange.step.Embedded
import dittocad.exchange.step.EmbeddedDocument
import dittocad.exchange.step.StepException
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.numbers
import dittocad.kernel.Tasks
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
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
            val evaluation = evaluator.evaluate(document, part.id)
            StepPart(
                part.name,
                evaluation.bodies.entries.sortedBy { it.key }.map { (id, body) ->
                    val colours = evaluation.colours[id]
                    StepSolid(nameOf(part, id), body, colours?.body, colours?.faces.orEmpty())
                },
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
     * new document of one part importing its solids, saying why an embedded document was set aside. Where not
     * [asDocument], the solids are imported whatever the file carries, as the user may ask of a .step that carries one.
     * The file is read and each solid's own file written by [tasks], side by side where the platform can.
     */
    fun read(text: String, file: String, asDocument: Boolean = true, tasks: Tasks = Tasks.ONE_BY_ONE): OpenedStep {
        val parsed = StepFile.parse(text, tasks)
        val notice = when (val embedded = EmbeddedDocument.read(parsed)) {
            is Embedded.Current -> if (asDocument) return OpenedStep(DocumentFormat.decode(embedded.document), embedded = true) else null
            Embedded.Changed ->
                "$file opened as its geometry and names: the dittoCAD document in it was set aside, because its solids or their " +
                    "names changed after dittoCAD wrote it, as when another program saves the file again"
            null -> null
        }
        val name = file.substringBeforeLast('.')
        // Each solid where the file puts it, a volume of its own named as the file names it; several are held together in
        // an element named after the file, which dissolves into them as any element does.
        val uses = StepSplit.of(parsed, name, tasks)
        val (holding, element) = if (uses.size > 1) Part(name = name).addingElement(name) else Part(name = name) to null
        val part = uses.fold(holding) { part, use ->
            part.adding(use.name, ImportedFeature(file, use.step, use.placing.numbers()), element = element).first
        }
        return OpenedStep(Document.of(part), notice)
    }

    /** A volume's name: the name its code or file gives it, or else the name of the feature that made it. */
    internal fun nameOf(part: Part, body: BodyId): String =
        body.value.substringAfter('/', "").ifEmpty { part.featureOrNull(body.creator)?.name ?: body.value }
}
