package dittocad.model.evaluation

import dittocad.exchange.step.ImportedSolid
import dittocad.exchange.step.StepImport
import dittocad.kernel.geometry.Tolerance
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part

/**
 * The solids of each STEP file a part imports, read once to [tolerance], however often a feature holding it is
 * computed again: as when the element it is in moves, or the file's solid is placed twice. Kept for the files the last
 * two evaluations held.
 */
internal class StepFiles(private val tolerance: Tolerance) {
    private val solids = HashMap<String, List<ImportedSolid>>()
    private var heldLastRun = emptySet<String>()

    /** STEP files read into solids rather than taken from those kept. */
    var read = 0
        private set

    /** The solids [step], a STEP file's text, holds: read the first time it is asked for. */
    fun solidsOf(step: String): List<ImportedSolid> = solids.getOrPut(step) { StepImport.read(step, tolerance).also { read++ } }

    /** Keeps only the files [part] holds now, and those it held at the evaluation before. */
    fun keepFor(part: Part) {
        val held = part.features.mapNotNullTo(HashSet()) { (it.definition as? ImportedFeature)?.step }
        solids.keys.retainAll(held + heldLastRun)
        heldLastRun = held
    }
}
