package dittocad.model.exchange

import dittocad.exchange.step.Embedded
import dittocad.exchange.step.EmbeddedDocument
import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepException
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepMaterial
import dittocad.exchange.step.StepProduct
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.StepSurfaces
import dittocad.exchange.step.StepUse
import dittocad.exchange.step.numbers
import dittocad.kernel.Tasks
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.remembered
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.linkPlacement
import dittocad.model.evaluation.withBlendsAsFeatures
import dittocad.model.evaluation.withFilletsExact

/**
 * A document written as a STEP file: its [text], and what of the document the file does not hold, each said plainly,
 * so the user is never left thinking a file holds what it does not.
 */
class WrittenStep(val text: String, val losses: List<String>)

/**
 * A document opened from a STEP file, and what the user should know about how it was read, if anything; [solids], where
 * its files' solids were read as it was read, holds them, to lend the evaluator that evaluates it ([Evaluator.lendFiles]).
 */
class OpenedStep(val document: Document, val notice: String? = null, val embedded: Boolean = false, val solids: Evaluator? = null)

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
        val products = document.parts.associate { part ->
            val evaluation = evaluator.evaluate(document, part.id)
            evaluation.problems.mapNotNullTo(losses) { problem ->
                problem.feature?.let { part.featureOrNull(it) }?.let { "${it.name} failed, so the solids lack it: ${problem.message}" }
            }
            val solids = evaluation.bodies.entries.sortedBy { it.key }.map { (id, body) ->
                val materials = evaluation.materials[id]
                StepSolid(
                    nameOf(part, id),
                    // Laid out for the file alone when it is written, and let go before the next is: a placement
                    // that reflects is no STEP placement, so the file holds the solid where it is.
                    { body.laidOutOnce() },
                    materials?.body?.exported,
                    materials?.faces.orEmpty().mapValues {
                        it.value.exported
                    },
                )
            }
            val material = part.fileMaterial?.takeIf { evaluation.bodies.keys.none { part.featureOrNull(it.creator)?.material != null } }
            part.id to StepProduct(part.name, solids, material = material)
        }
        if (products.values.all { it.solids.isEmpty() }) throw StepException("$title has no volume to write")
        val embedded = if (embed) DocumentFormat.encode(document) else null
        // A document of several parts is an assembly of them, each a product of its own, as other systems hold parts, its
        // assemblies nested as the document nests them.
        val text = if (document.parts.size > 1 || document.assemblies.isNotEmpty()) {
            StepExport.writeTree(StepProduct(title, uses = StepTree(document, products).usesIn(null)), timestamp, document = embedded)
        } else {
            val part = products.values.single()
            StepExport.write(title, part.solids, timestamp, document = embedded, material = part.material)
        }
        if (!embed) losses += plainLoss(document)
        return WrittenStep(text, losses.distinct())
    }

    /**
     * The products of [document]'s parts and assemblies, each written once: a part with its solids, in its own
     * coordinates; an assembly with what it holds. A linked instance is a use of its source's product where the instance
     * stands, as another system holds a part or a sub-assembly used again; a mirrored one, which no placement can stand,
     * a product of its own.
     */
    private class StepTree(private val document: Document, private val products: Map<PartId, StepProduct>) {
        private val parts = document.parts.associateBy { it.id }
        private val assemblies = document.assemblies.associateBy { it.id }
        private val assemblyProducts = LinkedHashMap<AssemblyId, StepProduct?>()

        /** The uses of what [holder] holds, in the order the document lists them; null for the document's own level. */
        fun usesIn(holder: AssemblyId?): List<StepUse> {
            val held = document.parts.filter { it.assembly == holder }.map { it.place to { useOf(it) } } +
                document.assemblies.filter { it.parent == holder }.map { it.place to { useOf(it) } }
            return held.sortedBy { it.first }.mapNotNull { it.second() }
        }

        private fun useOf(part: Part): StepUse? {
            // An instance of an instance stands for the first source, whose product it uses.
            val source = generateSequence(part) { it.link?.takeUnless { link -> link.mirrored }?.let { link -> parts[link.source] } }.last()
            val product = products[source.id]?.takeIf { it.solids.isNotEmpty() } ?: return null
            return StepUse(product, part.name, frameOf(Joining.placementOf(document, part.id)))
        }

        private fun useOf(assembly: Assembly): StepUse? {
            val link = assembly.link?.takeIf { !it.mirrored && it.source in assemblies }
                ?: return productOf(assembly.id)?.let { StepUse(it, assembly.name) }
            return productOf(link.source)?.let { StepUse(it, assembly.name, frameOf(linkPlacement(link))) }
        }

        private fun productOf(assembly: AssemblyId): StepProduct? = assemblyProducts.remembered(assembly) {
            usesIn(assembly).takeIf { it.isNotEmpty() }?.let { StepProduct(assemblies.getValue(assembly).name, uses = it) }
        }

        private fun frameOf(placement: Transform) = Frame(placement.translation, placement.direction(Vec3.X), placement.direction(Vec3.Y))
    }

    /**
     * What a plain STEP file leaves out of [document], in plain words short enough to read whole in a notice's two lines
     * (docs/ux-standards.md, Notices): the shapes alone are in it; the elements that make them, and the parameters, are
     * not, and the export's switch that keeps them is named. Never in the code's words (no "feature").
     */
    private fun plainLoss(document: Document): String {
        val features = document.parts.flatMap { it.features }
        val kinds = listOf(
            counted(features.count { it.definition is SketchFeature }, "sketch", "sketches"),
            counted(features.count { it.definition is CodeFeature }, "script", "scripts"),
        ).filterNotNull().joinToString(", ")
        val parameters = document.parts.sumOf { it.parameters.size }
        val one = features.size + parameters == 1
        val made = listOfNotNull(
            counted(features.size, "element", "elements")?.let { if (kinds.isEmpty()) it else "$it ($kinds)" },
            counted(parameters, "parameter", "parameters"),
        ).joinToString(" and ")
        if (made.isEmpty()) return "Plain STEP holds the shapes alone"
        return "Plain STEP holds the shapes alone, not the $made that ${if (one) "makes" else "make"} them; " +
            "\"Include dittoCAD project data\" keeps ${if (one) "it" else "them"}"
    }

    private fun counted(n: Int, one: String, many: String): String? = if (n > 0) "$n ${if (n == 1) one else many}" else null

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
        val document = assemblyOf(uses, file) ?: Document.of(partOf(uses, file, name))
        StepSplit.readBy(readersOf(document, uses))
        // Its fillets and chamfers are rows as it is read, once: the document changes after only as its user changes it.
        // The solids are read once for that, kept for evaluating the document ([OpenedStep.solids]).
        val solids = Evaluator(tasks = tasks)
        val found = document.withFilletsExact(solids, tasks).withBlendsAsFeatures(solids, tasks)
        val said = listOfNotNull(notice, surfaceNote(StepSurfaces.namesIn(parsed))) + blendNote(found.told)
        return OpenedStep(found.document, said.joinToString("; ").ifEmpty { null }, solids = solids)
    }

    /**
     * How many parts of [document] hold each solid's own file of [uses]: a part reads a file once however many of its
     * volumes import it, and a linked copy of a part reads nothing of its own.
     */
    private fun readersOf(document: Document, uses: List<SolidUse>): Map<String, Int> {
        val held = document.parts.flatMap { part ->
            part.features.mapNotNullTo(LinkedHashSet()) { (it.definition as? ImportedFeature)?.takeIf { it.fromFile }?.step }
        }.groupingBy { it }.eachCount()
        return uses.associate { use -> use.step to (held[use.packed] ?: 0) }
    }

    /** The part of [uses] of the solids of [file], named [name]: each a volume of its own, in the elements nesting them. */
    fun partOf(uses: List<SolidUse>, file: String, name: String): Part {
        // A file's solids are separate volumes, as every CAD system reads them, never joined into one.
        val (holding, element) = if (uses.size > 1) Part(name = name).addingElement(name, joined = false) else Part(name = name) to null
        val assemblies = LinkedHashMap<String, ElementId>()
        return uses.fold(holding.withMaterialOf(uses)) { start, use ->
            val (grouped, inside) = use.within.fold(start to element) { (part, parent), assembly ->
                assemblies[assembly.key]?.let { return@fold part to it }
                part.addingElement(assembly.name, parent, joined = false).also { (_, id) -> assemblies[assembly.key] = id }
            }
            grouped.adding(use.name, ImportedFeature(file, use.packed, use.placing.numbers()), element = inside).first
        }
    }

    /** A volume's name: the name its code or file gives it, or else the name of the feature that made it. */
    internal fun nameOf(part: Part, body: BodyId): String =
        body.value.substringAfter('/', "").ifEmpty { part.featureOrNull(body.creator)?.name ?: body.value }
}

/** A product's material stays underneath a choice made on its volumes. */
val Part.fileMaterial: StepMaterial? get() = fileMaterialName?.let { StepMaterial(it, fileDensityKgPerM3) }

internal fun Part.withMaterialOf(uses: List<SolidUse>): Part {
    val material = uses.firstOrNull()?.material ?: return this
    if (uses.any { it.material != material }) return this
    return copy(fileMaterialName = material.name, fileDensityKgPerM3 = material.densityKgPerM3)
}

/** The most solids' notes one notice carries, and the most names; a file of many solids would otherwise cover the viewport with it. */
private const val NOTE_SOLIDS = 3

/**
 * That the surface bodies of a file, going by [names], were left out: how many, and the first few named; null where the
 * file has none. A body the file names nowhere is only counted.
 */
internal fun surfaceNote(names: List<String>): String? {
    if (names.isEmpty()) return null
    val left = if (names.size == 1) "1 surface body was" else "${names.size} surface bodies were"
    val told = names.filter { it.isNotEmpty() }.distinct().take(NOTE_SOLIDS)
    val more = names.size - told.size
    val which = if (told.isEmpty()) "" else told.joinToString(", ", " (") + if (more > 0) " and $more more)" else ")"
    return "$left not imported$which: only volumes are"
}

/** [said], each solid's note of blends it could not read, as one notice: the first few in full and a count of the rest; none where empty. */
internal fun blendNote(said: List<String>): List<String> {
    if (said.isEmpty()) return emptyList()
    val rest = said.size - NOTE_SOLIDS
    return listOf(said.take(NOTE_SOLIDS).joinToString("; ") + if (rest > 0) "; and $rest more left as the file has them" else "")
}
