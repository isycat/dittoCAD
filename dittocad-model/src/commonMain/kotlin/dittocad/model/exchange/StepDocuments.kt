package dittocad.model.exchange

import dittocad.exchange.step.Embedded
import dittocad.exchange.step.EmbeddedDocument
import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepException
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.numbers
import dittocad.kernel.Tasks
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining

/**
 * A document written as a STEP file: its [text], and what of the document the file does not hold, each said plainly,
 * so the user is never left thinking a file holds what it does not.
 */
class WrittenStep(val text: String, val losses: List<String>)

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
    fun write(document: Document, title: String, evaluator: Evaluator, timestamp: String, embed: Boolean): String =
        written(document, title, evaluator, timestamp, embed).text

    /**
     * [document] written as [write] writes it, with what the file leaves out: every feature that failed, whose volume or
     * change is missing from the solids; and, in a plain file, the document itself, which only a `.stepx` carries.
     */
    fun written(document: Document, title: String, evaluator: Evaluator, timestamp: String, embed: Boolean): WrittenStep {
        val losses = ArrayList<String>()
        val parts = document.parts.map { part ->
            val evaluation = evaluator.evaluate(document, part.id)
            evaluation.problems.mapNotNullTo(losses) { problem ->
                problem.feature?.let { part.featureOrNull(it) }?.let { "${it.name} failed, so the solids lack it: ${problem.message}" }
            }
            StepPart(
                part.name,
                evaluation.bodies.entries.sortedBy { it.key }.map { (id, body) ->
                    // A STEP file holds colours alone: a material is written as the one colour that says most of it.
                    val materials = evaluation.materials[id]
                    StepSolid(nameOf(part, id), body, materials?.body?.exported, materials?.faces.orEmpty().mapValues { it.value.exported })
                },
                // Each part used where it stands in the document, its solids in its own coordinates.
                listOf(Joining.placementOf(document, part.id).let { Frame(it.translation, it.direction(Vec3.X), it.direction(Vec3.Y)) }),
            )
        }.filter { it.solids.isNotEmpty() }
        if (parts.isEmpty()) throw StepException("$title has no volume to write")
        val embedded = if (embed) DocumentFormat.encode(document) else null
        // A document of several parts is an assembly of them, each a product of its own, as other systems hold parts.
        val text = if (document.parts.size > 1) {
            StepExport.writeAssembly(title, parts, timestamp, document = embedded)
        } else {
            StepExport.write(title, parts.single().solids, timestamp, document = embedded)
        }
        if (!embed) losses += plainLoss(document)
        return WrittenStep(text, losses.distinct())
    }

    /** What a plain STEP file leaves out of [document]: all that makes the solids, which the file holds only as made. */
    private fun plainLoss(document: Document): String {
        val features = document.parts.flatMap { it.features }
        val counted = listOf(
            Triple(features.size, "feature", "features"),
            Triple(features.count { it.definition is SketchFeature }, "sketch", "sketches"),
            Triple(features.count { it.definition is CodeFeature }, "script", "scripts"),
            Triple(document.parts.sumOf { it.parameters.size }, "parameter", "parameters"),
        ).filter { it.first > 0 }.joinToString(", ") { (n, one, many) -> "$n ${if (n == 1) one else many}" }
        return "Only the solids as made, their names and colours are in the file, not ${counted.ifEmpty { "the document" }}"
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
        // An assembly opens as parts and assemblies (assemblyOf); a file of one product as one part, each solid where the
        // file puts it, a volume of its own named as the file names it.
        val uses = StepSplit.of(parsed, name, tasks)
        return OpenedStep(assemblyOf(uses, file) ?: Document.of(partOf(uses, file, name)), notice)
    }

    /** The part of [uses] of the solids of [file], named [name]: each a volume of its own, in the elements nesting them. */
    fun partOf(uses: List<SolidUse>, file: String, name: String): Part {
        // A file's solids are separate volumes, as every CAD system reads them, never joined into one.
        val (holding, element) = if (uses.size > 1) Part(name = name).addingElement(name, joined = false) else Part(name = name) to null
        val assemblies = HashMap<String, ElementId>()
        return uses.fold(holding) { start, use ->
            val (grouped, inside) = use.within.fold(start to element) { (part, parent), assembly ->
                assemblies[assembly.key]?.let { return@fold part to it }
                part.addingElement(assembly.name, parent, joined = false).also { (_, id) -> assemblies[assembly.key] = id }
            }
            grouped.adding(use.name, ImportedFeature(file, use.step, use.placing.numbers()), element = inside).first
        }
    }

    /** A volume's name: the name its code or file gives it, or else the name of the feature that made it. */
    internal fun nameOf(part: Part, body: BodyId): String =
        body.value.substringAfter('/', "").ifEmpty { part.featureOrNull(body.creator)?.name ?: body.value }
}
