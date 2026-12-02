package dittocad.model.evaluation

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepException
import dittocad.exchange.step.StepImport
import dittocad.kernel.KeptAmong
import dittocad.kernel.Tasks
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import dittocad.model.document.Document
import dittocad.model.document.Feature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part

/**
 * The solids of each STEP file a part imports, read once to [tolerance], however often a feature holding it is
 * computed again: as when the element it is in moves, or the file's solid is placed twice. Kept for the files the last
 * two evaluations held. The files a part holds that are not kept yet are read through [tasks], each on its own, and
 * the faces of each solid read are checked through them.
 */
internal class StepFiles(private val tolerance: Tolerance, private val tasks: Tasks) {
    private val solids = HashMap<PackedText, List<ImportedSolid>>()

    /** The solids of each file read here, by the file's text: asked of, read nothing. */
    val kept: Map<PackedText, List<ImportedSolid>> get() = solids
    private var heldLastRun = emptySet<PackedText>()
    private val named = HashMap<ImportedSolid, KeptAmong<Body>>()

    /** STEP files read into solids rather than taken from those kept. */
    var read = 0
        private set

    /**
     * The solids [step], a STEP file's text, holds: read the first time it is asked for. Where [leave], a file split
     * from one just read is left for the evaluator that opens it ([StepImport.read]).
     */
    fun solidsOf(step: PackedText, leave: Boolean = false): List<ImportedSolid> =
        solids.getOrPut(step) { StepImport.read(step.text(), tolerance, tasks, leave).also { read++ } }

    /**
     * [solid]'s body with its faces named into [scope] and, where [by] is given, carried by it: the same body each time it
     * is asked for so. Each step of a drag of one of its faces computes the feature anew, and a
     * body made anew has none of what was worked out of the last, so every step's move began cold (a Voron toolhead's
     * flat face: a step 100-200 ms where it is 30-50 ms on the body kept).
     */
    fun named(solid: ImportedSolid, scope: String, by: Transform?): Body = named.getOrPut(solid) { KeptAmong(PLACINGS) }.of(scope to by) {
        val named = solid.body.renamed { FaceName(scope + it.value) }
        if (by == null) named else named.transformed(by)
    }

    /**
     * Reads every file the features of [part] that are not suppressed hold and that is not kept yet, all handed to the
     * tasks together: one file's solids share nothing with another's. A file that cannot be read is left to its
     * feature, which says why.
     */
    fun readFor(part: Part) {
        val wanted = unreadOf(part)
        if (wanted.isEmpty()) return
        wanted.zip(tasks.all(wanted.map { step -> { readable(step) } })).forEach { (step, found) -> keep(step, found) }
    }

    /** Reads the file [feature] of [part] holds, the one feature an edit changed, where it is not kept yet ([readFor]). */
    fun readFor(part: Part, feature: Feature) {
        val step = (feature.definition as? ImportedFeature)?.takeIf { it.fromFile && !feature.suppressed }?.step ?: return
        if (step !in solids) readFor(part)
    }

    /** Whether the file [feature] holds, where it holds one and is not suppressed, is kept. */
    fun keeps(feature: Feature): Boolean =
        (feature.definition as? ImportedFeature)?.takeIf { it.fromFile && !feature.suppressed }?.step?.let { it in solids } ?: true

    /** The files the features of [part] that are not suppressed hold and that are not kept yet. */
    fun unreadOf(part: Part): List<PackedText> = part.features.filterNot {
        it.suppressed
    }.mapNotNull { (it.definition as? ImportedFeature)?.takeIf { it.fromFile }?.step }
        .distinct().filter { it !in solids }

    /**
     * Keeps the solids [found] in [step], read elsewhere; nothing where it could not be read, which its feature says.
     * The reading is counted as this one's where it was [counted] for it.
     */
    fun keep(step: PackedText, found: List<ImportedSolid>?, counted: Boolean = true) {
        found?.let {
            solids[step] = it
            if (counted) read++
        }
    }

    /** The solids [step] holds, or null where it cannot be read. */
    fun readable(step: PackedText): List<ImportedSolid>? = try {
        StepImport.read(step.text(), tolerance, tasks)
    } catch (expected: StepException) {
        null
    }

    /** Gives [to] the solids of each file [part] holds that this keeps and [to] does not, read here: none read again. */
    fun lend(to: StepFiles, part: Part) = to.unreadOf(part).forEach { step -> solids[step]?.let { to.keep(step, it, counted = false) } }

    /** Keeps only the files [part] holds now, and those it held at the evaluation before. */
    fun keepFor(part: Part) {
        val held = part.features.mapNotNullTo(HashSet()) { (it.definition as? ImportedFeature)?.takeIf { it.fromFile }?.step }
        solids.keys.retainAll(held + heldLastRun)
        heldLastRun = held
        named.keys.retainAll(solids.values.flatten().toSet())
    }

    private companion object {
        // The placings of one solid kept: the file's solid placed twice, each where it was and where it is moved to.
        const val PLACINGS = 4
    }
}

/** The solids of every file [document]'s parts hold that this has read already ([Evaluator.readAhead]), each once. Reads nothing. */
fun Evaluator.solidsRead(document: Document): List<Body> = document.parts.flatMap { part ->
    part.features.mapNotNull { (it.definition as? ImportedFeature)?.takeIf { it.fromFile }?.step }.distinct()
        .flatMap { keptSolidsOf(part, it).orEmpty() }
}.map { it.body }.distinct()
