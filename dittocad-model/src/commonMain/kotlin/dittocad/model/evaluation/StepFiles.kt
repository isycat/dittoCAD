package dittocad.model.evaluation

import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepException
import dittocad.exchange.step.StepImport
import dittocad.kernel.Tasks
import dittocad.kernel.geometry.Tolerance
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part

/**
 * The solids of each STEP file a part imports, read once to [tolerance], however often a feature holding it is
 * computed again: as when the element it is in moves, or the file's solid is placed twice. Kept for the files the last
 * two evaluations held. The files a part holds that are not kept yet are read through [tasks], each on its own, and
 * the faces of each solid read are checked through them.
 */
internal class StepFiles(private val tolerance: Tolerance, private val tasks: Tasks) {
    private val solids = HashMap<String, List<ImportedSolid>>()
    private var heldLastRun = emptySet<String>()

    /** STEP files read into solids rather than taken from those kept. */
    var read = 0
        private set

    /** The solids [step], a STEP file's text, holds: read the first time it is asked for. */
    fun solidsOf(step: String): List<ImportedSolid> = solids.getOrPut(step) { StepImport.read(step, tolerance, tasks).also { read++ } }

    /**
     * Reads every file the features of [part] that are not suppressed hold and that is not kept yet, all handed to the
     * tasks together: one file's solids share nothing with another's. A file that cannot be read is left to its
     * feature, which says why.
     */
    fun readFor(part: Part) {
        val wanted = part.features.filterNot {
            it.suppressed
        }.mapNotNull { (it.definition as? ImportedFeature)?.takeIf { it.fromFile }?.step }
            .distinct().filter { it !in solids }
        if (wanted.isEmpty()) return
        val found = tasks.all(wanted.map { step -> { readable(step) } })
        wanted.zip(found).forEach { (step, readable) -> readable?.let { solids[step] = it } }
        read += found.count { it != null }
    }

    private fun readable(step: String): List<ImportedSolid>? = try {
        StepImport.read(step, tolerance, tasks)
    } catch (expected: StepException) {
        null
    }

    /** Keeps only the files [part] holds now, and those it held at the evaluation before. */
    fun keepFor(part: Part) {
        val held = part.features.mapNotNullTo(HashSet()) { (it.definition as? ImportedFeature)?.takeIf { it.fromFile }?.step }
        solids.keys.retainAll(held + heldLastRun)
        heldLastRun = held
    }
}
