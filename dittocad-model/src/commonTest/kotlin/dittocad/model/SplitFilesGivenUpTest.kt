package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.ImportedFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * An assembly's solids are each written as a file of their own, kept parsed for the parts that read them as the file
 * opens. A solid placed many times is read by one part, its linked copies reading nothing: kept for each placement, the
 * RC buggy's 115 such files stayed parsed for nothing, 156 MB held while it was open. Once every part has read its files,
 * none is kept: each is parsed again if it is read again.
 */
@OptIn(ExperimentalAtomicApi::class)
class SplitFilesGivenUpTest {
    @Test
    fun noSolidsFileStaysParsedOnceEveryPartHasReadIt() {
        val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
        val base = Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()
        val placings = (0 until PLACINGS).map { Frame(Vec3(50.0 * it, 0.0, 0.0), Vec3.X, Vec3.Y) }
        val text = StepExport.writeAssembly(
            "stand",
            listOf(StepPart("Base", listOf(StepSolid("base", base))), StepPart("Block", listOf(StepSolid("block", block)), placings)),
            "2026-11-26T00:00:00",
        )
        val document = StepDocuments.read(text, "stand.step").document
        val evaluator = Evaluator()
        document.parts.forEach { evaluator.evaluate(document, it.id) }
        val files = document.parts.flatMap { part -> part.features.mapNotNull { (it.definition as? ImportedFeature)?.step } }.distinct()
        assertEquals(2, files.size, "one file for each solid")
        val before = StepFile.parsed.load()
        files.forEach { StepImport.read(it.text()) }
        assertEquals(files.size, StepFile.parsed.load() - before, "each file parsed again: none was kept")
    }

    private companion object {
        const val PLACINGS = 4
    }
}
